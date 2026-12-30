import { createServiceFactory, mockProvider, SpectatorService } from '@openng/spectator/vitest';
import { of, Subject } from 'rxjs';
import { Mock, vi } from 'vitest';

import { DynamicDialogConfig } from 'primeng/dynamicdialog';

import { DotContentletEditUrlService } from '@dotcms/data-access';
import { DotCMSContentlet } from '@dotcms/dotcms-models';
import { DotSidePanelRef } from '@dotcms/ui';
import { createFakeContentlet } from '@dotcms/utils-testing';

import { EditContentHost } from './edit-content-host.model';
import { OverlayEditContentHost } from './overlay-edit-content-host';

import { DotEditContentRequest } from '../../models/dot-edit-content-request.model';
import { DotOpenContentEvent } from '../../models/dot-open-content-event.model';
import { DotEditContentOpenerService } from '../../opener/dot-edit-content-opener.service';
import { DotRelatedContentNavigationStore } from '../../store/dot-related-content-navigation.store';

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

describe('OverlayEditContentHost', () => {
    let spectator: SpectatorService<OverlayEditContentHost>;
    let host: OverlayEditContentHost;
    let relatedNav: { appendToTrail: Mock; titleCache: Mock; registerTitle: Mock };
    let config: DynamicDialogConfig;

    const createHost = createServiceFactory({
        service: OverlayEditContentHost,
        providers: [
            mockProvider(DotRelatedContentNavigationStore, {
                appendToTrail: vi.fn().mockReturnValue(['inode-a', 'inode-b']),
                titleCache: vi.fn().mockReturnValue({ 'inode-a': 'A', 'inode-b': 'B' }),
                registerTitle: vi.fn()
            }),
            mockProvider(DynamicDialogConfig, { data: undefined }),
            mockProvider(DotEditContentOpenerService, {
                open: vi.fn(() => new DotSidePanelRef(() => undefined))
            }),
            mockProvider(DotContentletEditUrlService, { resolveEditor: vi.fn() })
        ]
    });

    beforeEach(() => {
        spectator = createHost();
        host = spectator.service;
        // Shared across tests (providers are evaluated once).
        (spectator.inject(DotEditContentOpenerService).open as Mock).mockClear();
        // Related content uses the new editor unless a test says otherwise.
        (spectator.inject(DotContentletEditUrlService).resolveEditor as Mock)
            .mockReset()
            .mockReturnValue(of({ editor: 'new', contentType: null }));
        relatedNav = spectator.inject(
            DotRelatedContentNavigationStore
        ) as unknown as typeof relatedNav;
        config = spectator.inject(DynamicDialogConfig);
    });

    it('reports that it navigates in place', () => {
        expect(host.inPlaceNavigation).toBe(true);
        expect(host.inPlaceNavigation$).toBeDefined();
    });

    it('starts with an empty per-instance trail (does not touch the shared store)', () => {
        expect(host.trail()).toEqual([]);
    });

    describe('resolveIdentity', () => {
        it('returns empty when the dialog config has no data', () => {
            config.data = undefined;
            expect(host.resolveIdentity()).toEqual({
                inode: undefined,
                contentTypeId: undefined
            });
        });

        // The UVE opens the editor on an experiment variant (#38303, FR-022).
        it('carries the experiment variant from the request', () => {
            config.data = { mode: 'edit', inode: 'inode-9', variantName: 'variant-a' };
            expect(host.resolveIdentity()).toEqual(
                expect.objectContaining({ inode: 'inode-9', variantName: 'variant-a' })
            );
        });

        // The side panel puts its request on the config (#38303).
        it('maps the inode and the content type from the request', () => {
            config.data = { mode: 'edit', inode: 'inode-9', contentType: 'Blog' };
            expect(host.resolveIdentity()).toEqual({
                inode: 'inode-9',
                contentTypeId: 'Blog'
            });
        });

        /**
         * A panel opened from a link names its content by identifier, and the opener fills in the
         * inode it found: a surface knows its own panel by either (#38303, FR-050).
         */
        it('carries the identifier of an edit, and none for a create', () => {
            config.data = { mode: 'edit', inode: 'inode-9', identifier: 'id-9' };
            expect(host.resolveIdentity()).toEqual(
                expect.objectContaining({ inode: 'inode-9', identifier: 'id-9' })
            );

            config.data = { mode: 'new', identifier: 'stale-id', contentType: 'Blog' };
            expect(host.resolveIdentity().identifier).toBeUndefined();
        });

        it('names no inode for a create, even if the request carries one', () => {
            config.data = { mode: 'new', inode: 'stale-inode', contentType: 'Blog' };
            expect(host.resolveIdentity()).toEqual(
                expect.objectContaining({ inode: undefined, contentTypeId: 'Blog' })
            );
        });

        // Content Drive starts a create in the language the list is filtered by (#37759, FR-003).
        it('carries the language the opener asked the content to start in', () => {
            config.data = { mode: 'new', contentType: 'Blog', languageId: 2 };

            expect(host.resolveIdentity()).toEqual(
                expect.objectContaining({ contentTypeId: 'Blog', languageId: 2 })
            );
        });
    });

    describe('leaveDeletedContent', () => {
        it('emits left$ so the side panel can close', () => {
            const leftSpy = vi.fn();
            host.left$.subscribe(leftSpy);

            host.leaveDeletedContent('SimpleWidget');

            expect(leftSpy).toHaveBeenCalledTimes(1);
        });

        it('stops reporting saves once the content is deleted', () => {
            const savedSpy = vi.fn();
            host.saved$.subscribe(savedSpy);

            host.leaveDeletedContent('SimpleWidget');
            host.reportSaved({ inode: 'x', title: 't' } as DotCMSContentlet);

            expect(savedSpy).not.toHaveBeenCalled();
        });
    });

    describe('saved$', () => {
        it('emits the contentlet reported via reportSaved', () =>
            new Promise<void>((done) => {
                const contentlet = { inode: 'x', title: 't' } as DotCMSContentlet;
                host.saved$.subscribe((c) => {
                    expect(c).toBe(contentlet);
                    done();
                });

                host.reportSaved(contentlet);
            }));
    });

    // A lock is not a save, but a listing shows the lock (#38379).
    describe('lockChanged$', () => {
        it('emits the contentlet reported via reportLockChanged', () =>
            new Promise<void>((done) => {
                const contentlet = { inode: 'x', locked: true } as DotCMSContentlet;
                host.lockChanged$.subscribe((c) => {
                    expect(c).toBe(contentlet);
                    done();
                });

                host.reportLockChanged(contentlet);
            }));
    });

    // Chrome intents overlay another context, so they are safe no-ops.
    it('treats title/breadcrumb as no-ops', () => {
        expect(() => host.setContentTitle('x')).not.toThrow();
        expect(() => host.addBreadcrumb({ label: 'x', url: '/y' })).not.toThrow();
    });

    describe('goToRestoredVersion', () => {
        it('emits an in-place reload for the restored inode (no route to navigate)', () =>
            new Promise<void>((done) => {
                host.inPlaceNavigation$.subscribe((request) => {
                    expect(request).toEqual({ inode: 'inode-restored' });
                    done();
                });

                host.goToRestoredVersion('inode-restored');
            }));
    });

    describe('goToSavedContent', () => {
        it('repoints the trail current crumb to the new inode after a save', () => {
            // A→B trail; save B into a new inode B'. The last crumb must follow.
            host.setTrail(['inode-a', 'inode-b']);

            host.goToSavedContent({ inode: 'inode-b2', title: 'B saved' }, 'inode-b');

            expect(relatedNav.registerTitle).toHaveBeenCalledWith('inode-b2', 'B saved');
            expect(host.trail().map((c) => c.inode)).toEqual(['inode-a', 'inode-b2']);
        });

        it('does nothing when the inode did not change', () => {
            host.setTrail(['inode-a', 'inode-b']);

            host.goToSavedContent({ inode: 'inode-b', title: 'B' }, 'inode-b');

            expect(host.trail().map((c) => c.inode)).toEqual(['inode-a', 'inode-b']);
        });
    });

    describe('goToRelatedContent', () => {
        it('emits a reload request carrying the DEFERRED trail (not committed yet)', () =>
            new Promise<void>((done) => {
                host.inPlaceNavigation$.subscribe((request) => {
                    expect(request).toEqual({ inode: 'inode-b', trail: ['inode-a', 'inode-b'] });
                    // Trail is NOT committed until setTrail is called by the layout.
                    expect(host.trail()).toEqual([]);
                    done();
                });

                host.goToRelatedContent(
                    { inode: 'inode-a', title: 'A' },
                    { inode: 'inode-b', title: 'B' }
                );

                expect(relatedNav.appendToTrail).toHaveBeenCalledWith(
                    [],
                    { inode: 'inode-a', title: 'A' },
                    { inode: 'inode-b', title: 'B' }
                );
            }));
    });

    describe('goToCrumb', () => {
        it('emits a reload request with the trimmed trail (deferred)', () =>
            new Promise<void>((done) => {
                host.inPlaceNavigation$.subscribe((request) => {
                    expect(request).toEqual({ inode: 'inode-a', trail: ['inode-a'] });
                    done();
                });

                host.goToCrumb('inode-a', ['inode-a']);
            }));
    });

    describe('reloadContent (locale switch)', () => {
        it('emits a reload request WITHOUT a trail, carrying the language', () =>
            new Promise<void>((done) => {
                host.inPlaceNavigation$.subscribe((request) => {
                    expect(request).toEqual({ inode: 'inode-5', languageId: 2 });
                    expect(request.trail).toBeUndefined();
                    done();
                });

                host.reloadContent('inode-5', 2);
            }));

        // The layout may still keep the old version (unsaved changes, "keep editing"), so asking
        // for the reload reports nothing yet (#37759, FR-020, T125).
        it('does not report the language when only asked to reload', () => {
            const spy = vi.fn();
            host.languageChanged$.subscribe(spy);

            host.reloadContent('inode-5', 2);

            expect(spy).not.toHaveBeenCalled();
        });
    });

    // The layout reports the language once the reload runs; the opener names it in its URL
    // (#37759, FR-020, FR-028, T125).
    describe('reportLanguage', () => {
        it('emits the language on languageChanged$', () => {
            const spy = vi.fn();
            host.languageChanged$.subscribe(spy);

            host.reportLanguage(2);

            expect(spy).toHaveBeenCalledWith(2);
        });
    });

    // The URL-only report: it names the language in the opener's URL without telling the
    // surface the editor changed language (UVE reloads its page on `languageChanged$`).
    describe('reportUrlLanguage', () => {
        it('emits the language on urlLanguage$ and not on languageChanged$', () => {
            const urlSpy = vi.fn();
            const languageSpy = vi.fn();
            host.urlLanguage$.subscribe(urlSpy);
            host.languageChanged$.subscribe(languageSpy);

            host.reportUrlLanguage(3, true);

            expect(urlSpy).toHaveBeenCalledWith(3);
            expect(languageSpy).not.toHaveBeenCalled();
        });

        it('emits the shown language when the translation was dismissed', () => {
            const urlSpy = vi.fn();
            host.urlLanguage$.subscribe(urlSpy);

            host.reportUrlLanguage(1, false);

            expect(urlSpy).toHaveBeenCalledWith(1);
        });
    });

    describe('setTrail', () => {
        it('commits the trail as this host instance current trail', () => {
            host.setTrail(['inode-a', 'inode-b']);
            expect(host.trail()).toEqual([
                { inode: 'inode-a', title: 'A' },
                { inode: 'inode-b', title: 'B' }
            ]);
        });
    });

    /**
     * A field asks the panel's host to open other content (#38303, R8). Inside a panel, a related
     * item the Relationship field names replaces the panel's content in place, with a breadcrumb;
     * anything else stacks a panel over this one. The discriminator is the event's `source`:
     * `'relationship' | 'block-editor'`.
     */
    /**
     * Content stacked over this panel goes to the panel, which emits it on its `openContent`
     * output with its own injector; the opener wires that output for every panel it opens, so the
     * stacked panel is written to the URL exactly when this one is (#38303, FR-044). The host never
     * opens it through the opener itself.
     */
    describe('openContent', () => {
        /** The opener's `open`, as the mock records it. */
        const opened = () => spectator.inject(DotEditContentOpenerService).open as Mock;

        /** The editor lookup for the related item's content type, as the mock records it. */
        const resolveEditor = () =>
            spectator.inject(DotContentletEditUrlService).resolveEditor as Mock;

        /** The requests the host handed its panel to stack, from now on. */
        const stacked = (): DotOpenContentEvent[] => {
            const events: DotOpenContentEvent[] = [];
            const withStream = host as unknown as {
                openContent$?: { subscribe: (next: (event: DotOpenContentEvent) => void) => void };
            };

            expect(
                withStream.openContent$,
                'the host hands stacked content to its panel'
            ).toBeDefined();
            withStream.openContent$?.subscribe((event) => events.push(event));

            return events;
        };

        /** The one request the host handed its panel, and that the opener was not called. */
        const stackedOnce = (events: DotOpenContentEvent[]): DotOpenContentEvent => {
            expect(events.length, 'the host stacks one panel').toBe(1);
            expect(opened().mock.calls.length, 'the host never opens it itself').toBe(0);

            return events[0];
        };

        describe('an existing item a Relationship field names', () => {
            it('opens it in place, as related content, and stacks no panel', () => {
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');

                openContent(host, {
                    request: { mode: 'edit', inode: 'inode-b', title: 'B', contentType: 'Blog' },
                    source: 'relationship',
                    from: { inode: 'inode-a', title: 'A' },
                    onSaved: vi.fn()
                });

                expect(resolveEditor()).toHaveBeenCalledWith('Blog');
                expect(goToRelatedContent).toHaveBeenCalledTimes(1);
                // The origin is the field's: inside a panel only the field knows what it shows.
                expect(goToRelatedContent.mock.calls[0][0]).toEqual({
                    inode: 'inode-a',
                    title: 'A'
                });
                expect(goToRelatedContent.mock.calls[0][1]).toEqual({
                    inode: 'inode-b',
                    title: 'B'
                });
                expect(opened().mock.calls.length).toBe(0);
            });

            it('starts a fresh trail in place when the field names no origin', () => {
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');
                const goToCrumb = vi.spyOn(host, 'goToCrumb');

                openContent(host, {
                    request: { mode: 'edit', inode: 'inode-b', title: 'B', contentType: 'Blog' },
                    source: 'relationship',
                    onSaved: vi.fn()
                });

                expect(goToCrumb).toHaveBeenCalledWith('inode-b', ['inode-b']);
                expect(goToRelatedContent).not.toHaveBeenCalled();
                expect(opened().mock.calls.length).toBe(0);
            });

            // #38664: this panel only holds the new editor, so a legacy item rendered in place
            // lost the dojo its custom fields need.
            it('stacks it, for the opener to pick its editor, when its type uses the legacy editor', () => {
                resolveEditor().mockReturnValue(of({ editor: 'legacy', contentType: null }));
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');
                const goToCrumb = vi.spyOn(host, 'goToCrumb');
                const navigations: unknown[] = [];
                host.inPlaceNavigation$?.subscribe((nav) => navigations.push(nav));
                const events = stacked();
                const onSaved = vi.fn();
                const request: DotEditContentRequest = {
                    mode: 'edit',
                    inode: 'inode-b',
                    title: 'B',
                    contentType: 'Banner'
                };

                openContent(host, {
                    request,
                    source: 'relationship',
                    from: { inode: 'inode-a', title: 'A' },
                    onSaved
                });

                expect(resolveEditor()).toHaveBeenCalledWith('Banner');
                // It carries the breadcrumb, so the stacked panel shows "Relating content" too.
                expect(stackedOnce(events)).toEqual({
                    request: {
                        ...request,
                        relatedTrail: [
                            { inode: 'inode-a', title: 'A' },
                            { inode: 'inode-b', title: 'B' }
                        ]
                    },
                    onSaved,
                    // The choice rides along, so the opener does not look the type up again.
                    resolved: { editor: 'legacy', contentType: null }
                });
                expect(relatedNav.appendToTrail).toHaveBeenCalledWith(
                    [],
                    { inode: 'inode-a', title: 'A' },
                    { inode: 'inode-b', title: 'B' }
                );
                expect(goToRelatedContent).not.toHaveBeenCalled();
                expect(goToCrumb).not.toHaveBeenCalled();
                expect(navigations).toEqual([]);
            });

            it('stacks a legacy-editor item with no breadcrumb when the field names no origin', () => {
                resolveEditor().mockReturnValue(of({ editor: 'legacy', contentType: null }));
                const events = stacked();
                const request: DotEditContentRequest = {
                    mode: 'edit',
                    inode: 'inode-b',
                    title: 'B',
                    contentType: 'Banner'
                };

                openContent(host, { request, source: 'relationship', onSaved: vi.fn() });

                expect(stackedOnce(events).request).toEqual(request);
            });

            it('ignores a second click while the first lookup is pending', () => {
                const pending = new Subject<{ editor: 'legacy'; contentType: null }>();
                resolveEditor().mockReturnValue(pending);
                const events = stacked();
                const click = () =>
                    openContent(host, {
                        request: {
                            mode: 'edit',
                            inode: 'inode-b',
                            title: 'B',
                            contentType: 'Banner'
                        },
                        source: 'relationship',
                        from: { inode: 'inode-a', title: 'A' },
                        onSaved: vi.fn()
                    });

                click();
                click();
                pending.next({ editor: 'legacy', contentType: null });
                pending.complete();

                expect(resolveEditor()).toHaveBeenCalledTimes(1);
                expect(stackedOnce(events).request.inode).toBe('inode-b');
            });

            it('navigates once in place on a double click of a new-editor item', () => {
                const pending = new Subject<{ editor: 'new'; contentType: null }>();
                resolveEditor().mockReturnValue(pending);
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');
                const click = () =>
                    openContent(host, {
                        request: {
                            mode: 'edit',
                            inode: 'inode-b',
                            title: 'B',
                            contentType: 'Blog'
                        },
                        source: 'relationship',
                        from: { inode: 'inode-a', title: 'A' },
                        onSaved: vi.fn()
                    });

                click();
                click();
                pending.next({ editor: 'new', contentType: null });
                pending.complete();

                expect(goToRelatedContent).toHaveBeenCalledTimes(1);
            });

            it('stacks it without a lookup when the field names no content type', () => {
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');
                const events = stacked();
                const request: DotEditContentRequest = {
                    mode: 'edit',
                    inode: 'inode-b',
                    title: 'B'
                };

                openContent(host, {
                    request,
                    source: 'relationship',
                    from: { inode: 'inode-a', title: 'A' },
                    onSaved: vi.fn()
                });

                expect(stackedOnce(events).request).toEqual(request);
                expect(resolveEditor()).not.toHaveBeenCalled();
                expect(goToRelatedContent).not.toHaveBeenCalled();
            });
        });

        describe('content a Relationship field asks to create', () => {
            const REQUEST: DotEditContentRequest = {
                mode: 'new',
                contentType: 'Blog',
                title: 'New Blog',
                relationship: {
                    parentContentletId: 'parent-inode',
                    relationshipName: 'blogs',
                    isParent: true
                }
            };

            it('hands it to the panel to stack', () => {
                const events = stacked();

                openContent(host, { request: REQUEST, source: 'relationship', onSaved: vi.fn() });

                expect(stackedOnce(events).request).toEqual(REQUEST);
            });

            it("hands every save of the stacked panel to the field, through the event's reply", () => {
                const events = stacked();
                const onSaved = vi.fn();
                const contentlet = createFakeContentlet({ identifier: 'created-id' });
                openContent(host, { request: REQUEST, source: 'relationship', onSaved });

                stackedOnce(events).onSaved?.(contentlet);

                expect(onSaved).toHaveBeenCalledWith(contentlet);
            });

            it('never replaces the panel content in place', () => {
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');

                openContent(host, { request: REQUEST, source: 'relationship', onSaved: vi.fn() });

                expect(goToRelatedContent).not.toHaveBeenCalled();
            });
        });

        describe('content a block editor names', () => {
            it('hands it to the panel to stack and never replaces the panel content', () => {
                const events = stacked();
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');
                const request: DotEditContentRequest = {
                    mode: 'edit',
                    inode: 'inode-c',
                    contentType: 'Blog'
                };

                openContent(host, { request, source: 'block-editor' });

                expect(stackedOnce(events).request).toEqual(request);
                expect(goToRelatedContent).not.toHaveBeenCalled();
            });
        });

        // Only an explicit Relationship edit replaces in place; anything unnamed stacks, which
        // never discards the panel's own content.
        describe('an edit that names no source', () => {
            it('hands it to the panel to stack', () => {
                const events = stacked();
                const goToRelatedContent = vi.spyOn(host, 'goToRelatedContent');
                const request: DotEditContentRequest = { mode: 'edit', inode: 'inode-d' };

                openContent(host, { request });

                expect(stackedOnce(events).request).toEqual(request);
                expect(goToRelatedContent).not.toHaveBeenCalled();
            });
        });
    });
});
