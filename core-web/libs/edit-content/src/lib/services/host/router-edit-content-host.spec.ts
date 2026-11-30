import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { EMPTY } from 'rxjs';
import { Mock, Mocked, vi } from 'vitest';

import { Component, ErrorHandler, Injector, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { ActivatedRouteSnapshot, provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DotSidePanelRef } from '@dotcms/ui';
import { createFakeContentlet } from '@dotcms/utils-testing';

import { EditContentHost } from './edit-content-host.model';
import { RouterEditContentHost } from './router-edit-content-host';

import { DotOpenContentEvent } from '../../models/dot-open-content-event.model';
import {
    DotEditContentOpenerService,
    DotEditContentOpenOptions
} from '../../opener/dot-edit-content-opener.service';
import {
    DotRelatedContentCrumb,
    DotRelatedContentNavigationStore
} from '../../store/dot-related-content-navigation.store';

/**
 * Asks a host to open content, as a field would (#38303). Fails with a clear message while the
 * host has no `openContent`.
 *
 * @param host The host under test.
 * @param event What the field hands it.
 */
const openContent = (host: EditContentHost, event: DotOpenContentEvent): void => {
    const withOpenContent = host as EditContentHost & {
        openContent?: (event: DotOpenContentEvent) => void;
    };

    expect(typeof withOpenContent.openContent, 'the host can open content').toBe('function');
    withOpenContent.openContent?.(event);
};

// Builds a fake ActivatedRouteSnapshot tree (root → ...leaf) so resolveIdentity's
// firstChild walk can be exercised.
const routeTree = (
    levels: { params?: Record<string, string>; queryParams?: Record<string, string> }[]
): ActivatedRouteSnapshot => {
    const nodes = levels.map(
        (l) =>
            ({
                params: l.params ?? {},
                queryParams: l.queryParams ?? {},
                firstChild: null
            }) as unknown as ActivatedRouteSnapshot
    );
    nodes.forEach((n, i) => {
        (n as { firstChild: ActivatedRouteSnapshot | null }).firstChild = nodes[i + 1] ?? null;
    });

    return nodes[0];
};

describe('RouterEditContentHost', () => {
    let spectator: SpectatorService<RouterEditContentHost>;
    let host: RouterEditContentHost;
    let router: Mocked<Pick<Router, 'navigate'>>;
    let title: Mocked<Pick<Title, 'setTitle'>>;
    let globalStore: { addNewBreadcrumb: Mock };
    let relatedNav: {
        registerTitle: Mock;
        buildTrailForSavedInode: Mock;
        appendToTrail: Mock;
        trailInodes: Mock;
        trail: ReturnType<typeof signal<DotRelatedContentCrumb[]>>;
    };

    const trailSignal = signal<DotRelatedContentCrumb[]>([]);

    const createHost = createServiceFactory({
        service: RouterEditContentHost,
        providers: [
            mockProvider(ErrorHandler),
            mockProvider(Router, {
                navigate: vi.fn().mockResolvedValue(true),
                // identityChanges$ subscribes to router.events at construction.
                events: EMPTY,
                routerState: {
                    snapshot: { root: routeTree([{}]) }
                }
            }),
            mockProvider(Title, { setTitle: vi.fn() }),
            mockProvider(GlobalStore, { addNewBreadcrumb: vi.fn() }),
            mockProvider(DotRelatedContentNavigationStore, {
                registerTitle: vi.fn(),
                buildTrailForSavedInode: vi.fn().mockReturnValue('a,b'),
                appendToTrail: vi.fn().mockReturnValue(['inode-a', 'inode-b']),
                trailInodes: vi.fn().mockReturnValue(['inode-a']),
                trail: trailSignal
            }),
            mockProvider(DotMessageService, {
                get: vi.fn().mockReturnValue('dotCMS')
            }),
            mockProvider(DotEditContentOpenerService, {
                open: vi.fn(() => new DotSidePanelRef(() => undefined))
            })
        ]
    });

    beforeEach(() => {
        trailSignal.set([]);
        spectator = createHost();
        host = spectator.service;
        router = spectator.inject(Router) as unknown as typeof router;
        title = spectator.inject(Title) as unknown as typeof title;
        globalStore = spectator.inject(GlobalStore) as unknown as typeof globalStore;
        relatedNav = spectator.inject(
            DotRelatedContentNavigationStore
        ) as unknown as typeof relatedNav;

        // The provider vi.fns are shared across tests (providers are evaluated
        // once); clear call history so per-test assertions are isolated.
        router.navigate.mockClear();
        relatedNav.registerTitle.mockClear();
        relatedNav.buildTrailForSavedInode.mockClear();
        relatedNav.appendToTrail.mockClear();
        (spectator.inject(DotEditContentOpenerService).open as Mock).mockClear();
    });

    /** Points the mocked router's current route at a single leaf. */
    const setRoute = (leaf: {
        params?: Record<string, string>;
        queryParams?: Record<string, string>;
    }) => {
        (
            router as unknown as { routerState: { snapshot: { root: ActivatedRouteSnapshot } } }
        ).routerState.snapshot.root = routeTree([leaf]);
    };

    it('reports that it does not navigate in place', () => {
        expect(host.inPlaceNavigation).toBe(false);
        expect(host.inPlaceNavigation$).toBeUndefined();
    });

    it('exposes the shared nav-store trail', () => {
        trailSignal.set([{ inode: 'x', title: 'X' }]);
        expect(host.trail()).toEqual([{ inode: 'x', title: 'X' }]);
    });

    it('setTrail is a no-op (the URL owns the full-screen trail)', () => {
        expect(() => host.setTrail(['a', 'b'])).not.toThrow();
    });

    describe('resolveIdentity', () => {
        it('reads id/contentType/folderPath from the leaf route', () => {
            (
                router as unknown as { routerState: { snapshot: { root: ActivatedRouteSnapshot } } }
            ).routerState.snapshot.root = routeTree([
                { params: { id: 'inode-1' }, queryParams: { folderPath: 'a/b/' } }
            ]);

            expect(host.resolveIdentity()).toEqual({
                inode: 'inode-1',
                contentTypeId: undefined,
                folderPath: 'a/b/'
            });
        });

        // Only `language_id` names a language (#38655); any other spelling is not read, so a new
        // content still starts in the default language for it.
        it('does not read a language from any param other than language_id', () => {
            (
                router as unknown as { routerState: { snapshot: { root: ActivatedRouteSnapshot } } }
            ).routerState.snapshot.root = routeTree([
                { params: { contentType: 'Blog' }, queryParams: { languageId: '2' } }
            ]);

            expect(host.resolveIdentity().languageId).toBeUndefined();
        });

        // A refresh or a shared link of a new, unsaved translation names its language (#38655).
        it('reads the language from the language_id query param', () => {
            setRoute({ params: { id: 'inode-1' }, queryParams: { language_id: '3' } });

            expect(host.resolveIdentity().languageId).toBe(3);
        });

        it.each(['abc', '0', '-1', '1.5', ''])(
            'ignores a language_id that is not a positive integer (%s)',
            (value) => {
                setRoute({ params: { id: 'inode-1' }, queryParams: { language_id: value } });

                expect(host.resolveIdentity().languageId).toBeUndefined();
            }
        );

        it('walks firstChild down to the leaf route (nested routes)', () => {
            (
                router as unknown as { routerState: { snapshot: { root: ActivatedRouteSnapshot } } }
            ).routerState.snapshot.root = routeTree([{}, {}, { params: { contentType: 'Blog' } }]);

            expect(host.resolveIdentity()).toEqual({
                inode: undefined,
                contentTypeId: 'Blog',
                folderPath: undefined
            });
        });
    });

    // Full-screen has no opener listing the content, so a lock change has nowhere to go (#38379).
    it('treats a reported lock change as a no-op', () => {
        expect(() =>
            host.reportLockChanged({ inode: 'x', locked: true } as DotCMSContentlet)
        ).not.toThrow();
    });

    describe('setContentTitle', () => {
        it('should append the platform suffix', () => {
            host.setContentTitle('My Content');

            expect(title.setTitle).toHaveBeenCalledWith('My Content - dotCMS');
        });
    });

    describe('addBreadcrumb', () => {
        it('should contribute a self-target breadcrumb to the global store', () => {
            host.addBreadcrumb({ label: 'My Content', url: '/dotAdmin/#/content/123' });

            expect(globalStore.addNewBreadcrumb).toHaveBeenCalledWith({
                label: 'My Content',
                target: '_self',
                url: '/dotAdmin/#/content/123'
            });
        });
    });

    describe('goToSavedContent', () => {
        it('should not navigate when the inode did not change', () => {
            host.goToSavedContent({ inode: '123', title: 'X' }, '123');

            expect(router.navigate).not.toHaveBeenCalled();
        });

        it('should reconcile the trail and navigate when the inode changed', () => {
            host.goToSavedContent({ inode: '456', title: 'New Version' }, '123');

            expect(relatedNav.registerTitle).toHaveBeenCalledWith('456', 'New Version');
            expect(relatedNav.buildTrailForSavedInode).toHaveBeenCalledWith('456');
            expect(router.navigate).toHaveBeenCalledWith(['/content', '456'], {
                replaceUrl: true,
                queryParams: { rc: 'a,b', language_id: null },
                queryParamsHandling: 'merge'
            });
        });

        it('should navigate when there was no previous inode', () => {
            host.goToSavedContent({ inode: '456', title: 'New Version' }, undefined);

            expect(router.navigate).toHaveBeenCalled();
        });
    });

    describe('leaveDeletedContent', () => {
        it('should navigate to the content listing filtered by the content type', () => {
            host.leaveDeletedContent('SimpleWidget');

            expect(router.navigate).toHaveBeenCalledWith(['/c/content'], {
                replaceUrl: true,
                queryParams: { filter: 'SimpleWidget' }
            });
        });
    });

    describe('goToRestoredVersion', () => {
        it('should not navigate when the inode did not change', () => {
            host.goToRestoredVersion('123', '123');

            expect(router.navigate).not.toHaveBeenCalled();
        });

        it('repoints the trail current crumb to the restored inode when it changed', () => {
            host.goToRestoredVersion('789', '123');

            expect(relatedNav.buildTrailForSavedInode).toHaveBeenCalledWith('789');
            expect(router.navigate).toHaveBeenCalledWith(['/content', '789'], {
                replaceUrl: true,
                queryParams: { rc: 'a,b', language_id: null },
                queryParamsHandling: 'merge'
            });
        });
    });

    describe('reloadContent (locale switch)', () => {
        it('repoints the trail current crumb to the new-locale inode', () => {
            host.reloadContent('789');

            expect(relatedNav.buildTrailForSavedInode).toHaveBeenCalledWith('789');
            expect(router.navigate).toHaveBeenCalledWith(['/content', '789'], {
                replaceUrl: true,
                queryParams: { rc: 'a,b', language_id: null },
                queryParamsHandling: 'merge'
            });
        });
    });

    // The URL names the language of a new, unsaved translation, so a refresh or a shared link
    // reopens it (#38655). Query-only and replace: no new history entry, no reload of the editor.
    // A navigation the router rejects (a guard or resolver that throws) goes to Angular's
    // ErrorHandler, not to an unhandled promise rejection, and does not reload the editor as if
    // it had landed.
    describe('a navigation the router rejects', () => {
        it('is reported to the ErrorHandler, and does not reload the editor', async () => {
            const errorHandler = spectator.inject(ErrorHandler);
            const emitted = vi.fn();
            const subscription = host.identityChanges$.subscribe(emitted);
            const error = new Error('guard failed');
            setRoute({ params: { id: '789' } });
            router.navigate.mockRejectedValueOnce(error);

            host.reloadContent('789');
            // Let the rejected navigation settle: then() passes it on, the handler gets it.
            await Promise.resolve();
            await Promise.resolve();

            expect(errorHandler.handleError).toHaveBeenCalledWith(error);
            expect(emitted).not.toHaveBeenCalled();
            subscription.unsubscribe();
        });
    });

    // Like the overlay host, it completes its own streams when the shell that provides it goes.
    it('completes identityChanges$ when destroyed', () => {
        const complete = vi.fn();
        const subscription = host.identityChanges$.subscribe({ complete });

        host.ngOnDestroy();

        expect(complete).toHaveBeenCalled();
        subscription.unsubscribe();
    });

    describe('reportUrlLanguage', () => {
        it('writes language_id for a pending translation, keeping the path', () => {
            setRoute({ params: { id: 'inode-1' } });

            host.reportUrlLanguage(3, true);

            expect(router.navigate).toHaveBeenCalledTimes(1);
            expect(router.navigate).toHaveBeenCalledWith([], {
                queryParams: { language_id: 3 },
                queryParamsHandling: 'merge',
                replaceUrl: true
            });
        });

        it('clears language_id when the editor went back to the version it shows', () => {
            setRoute({ params: { id: 'inode-1' }, queryParams: { language_id: '3' } });

            host.reportUrlLanguage(1, false);

            expect(router.navigate).toHaveBeenCalledTimes(1);
            expect(router.navigate).toHaveBeenCalledWith([], {
                queryParams: { language_id: null },
                queryParamsHandling: 'merge',
                replaceUrl: true
            });
        });

        it('does not navigate when the URL already names the pending language', () => {
            setRoute({ params: { id: 'inode-1' }, queryParams: { language_id: '3' } });

            host.reportUrlLanguage(3, true);

            expect(router.navigate).not.toHaveBeenCalled();
        });

        it('does not navigate when there is no language_id to clear', () => {
            setRoute({ params: { id: 'inode-1' } });

            host.reportUrlLanguage(1, false);

            expect(router.navigate).not.toHaveBeenCalled();
        });
    });

    describe('goToRelatedContent', () => {
        it('should append to the trail and navigate with the rc query param', () => {
            host.goToRelatedContent(
                { inode: 'inode-a', title: 'A' },
                { inode: 'inode-b', title: 'B' }
            );

            expect(relatedNav.appendToTrail).toHaveBeenCalledWith(
                ['inode-a'],
                { inode: 'inode-a', title: 'A' },
                { inode: 'inode-b', title: 'B' }
            );
            expect(router.navigate).toHaveBeenCalledWith(['/content', 'inode-b'], {
                queryParams: { rc: 'inode-a,inode-b', language_id: null },
                queryParamsHandling: 'merge'
            });
        });
    });

    describe('goToCrumb', () => {
        it('should navigate with the trimmed trail as rc', () => {
            host.goToCrumb('inode-a', ['inode-a', 'inode-b']);

            expect(router.navigate).toHaveBeenCalledWith(['/content', 'inode-a'], {
                queryParams: { rc: 'inode-a,inode-b', language_id: null },
                queryParamsHandling: 'merge'
            });
        });

        it('should clear rc when the trail collapses to a single crumb', () => {
            host.goToCrumb('inode-a', ['inode-a']);

            expect(router.navigate).toHaveBeenCalledWith(['/content', 'inode-a'], {
                queryParams: { rc: null, language_id: null },
                queryParamsHandling: 'merge'
            });
        });
    });

    /**
     * A field asks the full-screen editor's host to open other content (#38303, R8). The editor
     * is a route, not a panel, so whatever the field asks for opens in a panel over it: the editor
     * stays mounted with its unsaved edits, and nothing navigates.
     */
    describe('openContent', () => {
        /** The opener's `open`, as the mock records it. */
        const opened = () => spectator.inject(DotEditContentOpenerService).open as Mock;

        it.each<[string, DotOpenContentEvent['request'], DotOpenContentEvent['source']]>([
            [
                'an existing item from a Relationship field',
                { mode: 'edit', inode: 'inode-b', title: 'B' },
                'relationship'
            ],
            [
                'a create from a Relationship field',
                {
                    mode: 'new',
                    contentType: 'Blog',
                    title: 'New Blog',
                    relationship: {
                        parentContentletId: 'parent-inode',
                        relationshipName: 'blogs',
                        isParent: true
                    }
                },
                'relationship'
            ],
            [
                'content a block editor names',
                { mode: 'edit', inode: 'inode-c', contentType: 'Blog' },
                'block-editor'
            ],
            ['an edit that names no source', { mode: 'edit', inode: 'inode-d' }, undefined]
        ])(
            'should open %s in a panel through the opener, with the host injector',
            (_label, request, source) => {
                const onSaved = vi.fn();
                const contentlet = createFakeContentlet({ identifier: 'saved-id' });

                openContent(host, { request, source, onSaved });

                expect(opened().mock.calls.length, 'the host opens a panel').toBe(1);
                const [openedRequest, options] = opened().mock.calls[0] as [
                    DotOpenContentEvent['request'],
                    DotEditContentOpenOptions
                ];
                expect(openedRequest).toEqual(request);
                // Compared by identity: printing an injector runs the worker out of memory.
                expect(options.injector === spectator.inject(Injector)).toBe(true);

                options.saved?.(contentlet);
                expect(onSaved).toHaveBeenCalledWith(contentlet);
            }
        );

        it('should never navigate or extend the related-content trail', () => {
            openContent(host, {
                request: { mode: 'edit', inode: 'inode-b', title: 'B' },
                source: 'relationship'
            });

            expect(router.navigate).not.toHaveBeenCalled();
            expect(relatedNav.appendToTrail).not.toHaveBeenCalled();
        });
    });
});

/** A stand-in for the editor route's component. */
@Component({ selector: 'dot-test-editor-route', template: '' })
class EditorRouteStubComponent {}

/**
 * The same report against the real router, to check the URL it produces: the path stays as it was
 * (an existing content, or a new one of a content type) and the other query params survive.
 */
describe('RouterEditContentHost — URL written by reportUrlLanguage', () => {
    let harness: RouterTestingHarness;
    let host: RouterEditContentHost;

    beforeEach(async () => {
        TestBed.configureTestingModule({
            providers: [
                provideRouter([
                    { path: 'content/new/:contentType', component: EditorRouteStubComponent },
                    { path: 'content/:id', component: EditorRouteStubComponent }
                ]),
                RouterEditContentHost,
                mockProvider(Title),
                mockProvider(GlobalStore),
                mockProvider(DotRelatedContentNavigationStore, {
                    trail: signal<DotRelatedContentCrumb[]>([]),
                    // No trail is active: `rc` stays cleared.
                    buildTrailForSavedInode: vi.fn().mockReturnValue(null)
                }),
                mockProvider(DotMessageService),
                mockProvider(DotEditContentOpenerService)
            ]
        });

        harness = await RouterTestingHarness.create();
        host = TestBed.inject(RouterEditContentHost);
    });

    it('adds language_id to an existing content URL, keeping rc', async () => {
        await harness.navigateByUrl('/content/inode-1?rc=a,b');

        host.reportUrlLanguage(3, true);
        await harness.fixture.whenStable();

        expect(TestBed.inject(Router).url).toBe('/content/inode-1?rc=a,b&language_id=3');
    });

    it('adds language_id to a new content URL, keeping the content type path', async () => {
        await harness.navigateByUrl('/content/new/Blog');

        host.reportUrlLanguage(3, true);
        await harness.fixture.whenStable();

        expect(TestBed.inject(Router).url).toBe('/content/new/Blog?language_id=3');
    });

    // The editor re-initializes on identityChanges$; writing the language must not trigger it.
    it('does not re-initialize the editor for a language_id-only change', async () => {
        await harness.navigateByUrl('/content/inode-1');
        const emitted = vi.fn();
        const subscription = host.identityChanges$.subscribe(emitted);

        host.reportUrlLanguage(3, true);
        await harness.fixture.whenStable();
        expect(emitted).not.toHaveBeenCalled();

        // Control: a change of inode does reach it.
        await harness.navigateByUrl('/content/inode-2');
        expect(emitted).toHaveBeenCalledTimes(1);

        subscription.unsubscribe();
    });

    // Back from an unsaved translation to the version it was copied from: same inode, so only the
    // forced reload re-initializes the editor over the blank draft.
    it('re-initializes the editor when a locale switch returns to the inode already in the URL', async () => {
        await harness.navigateByUrl('/content/inode-1');
        const emitted = vi.fn();
        const subscription = host.identityChanges$.subscribe(emitted);

        host.reportUrlLanguage(2, true);
        await harness.fixture.whenStable();
        host.reloadContent('inode-1');
        await harness.fixture.whenStable();

        expect(emitted).toHaveBeenCalledTimes(1);
        expect(TestBed.inject(Router).url).toBe('/content/inode-1');

        subscription.unsubscribe();
    });

    it('re-initializes the editor once, not twice, when a locale switch changes the inode', async () => {
        await harness.navigateByUrl('/content/inode-1?language_id=2');
        const emitted = vi.fn();
        const subscription = host.identityChanges$.subscribe(emitted);

        host.reloadContent('inode-2');
        await harness.fixture.whenStable();

        expect(emitted).toHaveBeenCalledTimes(1);
        expect(TestBed.inject(Router).url).toBe('/content/inode-2');

        subscription.unsubscribe();
    });

    it('removes language_id when the translation is dismissed', async () => {
        await harness.navigateByUrl('/content/inode-1?language_id=3');

        host.reportUrlLanguage(1, false);
        await harness.fixture.whenStable();

        expect(TestBed.inject(Router).url).toBe('/content/inode-1');
    });
});

/** Every emission of `identityChanges$` heard by {@link SubscribingEditorStubComponent}. */
const heardByEditor = vi.fn();

/**
 * Stands in for the editor layout, which subscribes to `identityChanges$` in its constructor,
 * during route activation and before the first `NavigationEnd`.
 */
@Component({ selector: 'dot-test-subscribing-editor', template: '' })
class SubscribingEditorStubComponent {
    constructor() {
        TestBed.inject(RouterEditContentHost)
            .identityChanges$.pipe(takeUntilDestroyed())
            .subscribe(heardByEditor);
    }
}

describe('RouterEditContentHost — identityChanges$ as the editor subscribes to it', () => {
    let harness: RouterTestingHarness;

    beforeEach(async () => {
        heardByEditor.mockClear();
        TestBed.configureTestingModule({
            providers: [
                provideRouter([{ path: 'content/:id', component: SubscribingEditorStubComponent }]),
                RouterEditContentHost,
                mockProvider(Title),
                mockProvider(GlobalStore),
                mockProvider(DotRelatedContentNavigationStore, {
                    trail: signal<DotRelatedContentCrumb[]>([]),
                    // No trail is active: `rc` stays cleared.
                    buildTrailForSavedInode: vi.fn().mockReturnValue(null)
                }),
                mockProvider(DotMessageService),
                mockProvider(DotEditContentOpenerService)
            ]
        });

        harness = await RouterTestingHarness.create();
    });

    it('does not emit for the first load, and emits once for a later change of inode', async () => {
        await harness.navigateByUrl('/content/inode-1');
        expect(heardByEditor).not.toHaveBeenCalled();

        await harness.navigateByUrl('/content/inode-2');
        expect(heardByEditor).toHaveBeenCalledTimes(1);
    });
});
