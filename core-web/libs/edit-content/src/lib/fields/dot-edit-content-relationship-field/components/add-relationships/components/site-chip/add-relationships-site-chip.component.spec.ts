import { Spectator, createComponentFactory, mockProvider } from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { Clipboard } from '@angular/cdk/clipboard';
import { signal } from '@angular/core';

import { DotHttpErrorManagerService, DotMessageService } from '@dotcms/data-access';
import { DotBrowsingService } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { AddRelationshipsSiteChipComponent } from './add-relationships-site-chip.component';

import { TREE_SELECT_MOCK, TREE_SELECT_SITES_MOCK } from '../../../../../../utils/mocks';
import { DotHostFolderFieldComponent } from '../../../../../dot-edit-content-host-folder-field/components/host-folder-field/host-folder-field.component';
import { AddRelationshipsStore } from '../../store/add-relationships.store';

/**
 * T105 — the scope chip must change the **search**, not just its own label.
 *
 * The first version wrote `site` through `DOT_FILTER_FACADE`, which the request builder never
 * reads, so the control moved a value nobody consumed and the results never changed. It also
 * hand-rolled a folder browser; this one delegates to the shared `dot-host-folder-field`, whose
 * value is `hostname:/path/`.
 */
describe('AddRelationshipsSiteChipComponent', () => {
    let spectator: Spectator<AddRelationshipsSiteChipComponent>;
    const ROOT_ASSET_PATH = '//demo.dotcms.com/';
    // Writable, so a spec can move the store's scope the way `setScope` and `reset()` do.
    const assetPath = signal(ROOT_ASSET_PATH);
    const setScope = vi.fn();

    const createComponent = createComponentFactory({
        component: AddRelationshipsSiteChipComponent,
        providers: [
            mockProvider(AddRelationshipsStore, {
                scopeLabel: () => 'demo.dotcms.com',
                assetPath,
                setScope
            })
        ],
        // The shared browser is stubbed: this spec is about the scope the chip reports, and
        // mounting the real one drags in its whole store and service chain for nothing.
        overrideComponents: [
            [
                AddRelationshipsSiteChipComponent,
                {
                    remove: { imports: [DotHostFolderFieldComponent] },
                    add: { imports: [MockComponent(DotHostFolderFieldComponent)] }
                }
            ]
        ]
    });

    beforeEach(() => {
        assetPath.set(ROOT_ASSET_PATH);
        setScope.mockClear();
        spectator = createComponent();
        spectator.detectChanges();
    });

    /**
     * Seeded in the shared browser's own `hostname:/path/` vocabulary, not in the chip's display
     * text: `writeValue` feeds that straight into `loadSites`, so any other shape opens an overlay
     * with no sites in it.
     */
    it('opens on the site currently being searched, in the browser vocabulary', () => {
        expect(spectator.component['scopeControl'].value).toBe('demo.dotcms.com:/');
    });

    it('re-scopes the search when a site is chosen', () => {
        spectator.component['scopeControl'].setValue('other.dotcms.com:/');

        expect(setScope).toHaveBeenCalledWith({ hostname: 'other.dotcms.com', path: undefined });
    });

    it('re-scopes to a folder when one is chosen', () => {
        spectator.component['scopeControl'].setValue('demo.dotcms.com:/blog/');

        expect(setScope).toHaveBeenCalledWith({
            hostname: 'demo.dotcms.com',
            path: '/blog/'
        });
    });

    it('ignores a value that carries no host', () => {
        spectator.component['scopeControl'].setValue(null);

        expect(setScope).not.toHaveBeenCalled();
    });

    /**
     * Found on a throttled connection: opening the dialog fired `/drive/search` twice, ~90ms
     * apart, with byte-identical bodies — so the first result set rendered and was then replaced by
     * an identical one.
     *
     * The seeding in `ngOnInit` is silent, but `dot-host-folder-field` is a `ControlValueAccessor`:
     * once it has resolved the current site it echoes the value back through `onChange`, which does
     * emit. This is obligation O9 — "a chip re-emitting its current selection must not reset paging"
     * — applied to scope, which does not travel through the filter facade and so was never covered
     * by it.
     */
    describe('the browser echoing back the scope it was seeded with', () => {
        it('does not re-scope when the echo matches the site being searched', () => {
            spectator.component['scopeControl'].setValue('demo.dotcms.com:/');

            expect(setScope).not.toHaveBeenCalled();
        });

        it('does not re-scope on the trailing-slash-free form of the same site', () => {
            spectator.component['scopeControl'].setValue('demo.dotcms.com:');

            expect(setScope).not.toHaveBeenCalled();
        });

        it('still re-scopes when the value is genuinely different', () => {
            spectator.component['scopeControl'].setValue('demo.dotcms.com:/blog/');

            expect(setScope).toHaveBeenCalledWith({
                hostname: 'demo.dotcms.com',
                path: '/blog/'
            });
        });
    });

    /**
     * #38302 — "Clear all" calls the store's `reset()`, which returns the scope to the site root.
     * The control used to be seeded once, so it kept the folder the editor had browsed to: the
     * browser stayed on that folder and choosing it again was a no-op that never re-scoped.
     */
    describe('when the store scope moves without the chip', () => {
        const ES_FOLDER = 'demo.dotcms.com:/es/';

        const chooseEsFolder = () => {
            spectator.component['scopeControl'].setValue(ES_FOLDER);
            // What the real store's `setScope` does with that choice.
            assetPath.set('//demo.dotcms.com/es/');
            spectator.detectChanges();
        };

        const resetDialog = () => {
            assetPath.set(ROOT_ASSET_PATH);
            spectator.detectChanges();
        };

        it('puts the browser back on the scope the store reset to', () => {
            chooseEsFolder();

            resetDialog();

            expect(spectator.component['scopeControl'].value).toBe('demo.dotcms.com:/');
        });

        it('does not re-scope while following the store', () => {
            chooseEsFolder();
            setScope.mockClear();

            resetDialog();

            expect(setScope).not.toHaveBeenCalled();
        });

        it('re-scopes to the same folder after each reset', () => {
            for (let round = 0; round < 3; round++) {
                chooseEsFolder();
                resetDialog();
            }

            expect(setScope).toHaveBeenCalledTimes(3);
            expect(setScope).toHaveBeenLastCalledWith({
                hostname: 'demo.dotcms.com',
                path: '/es/'
            });
        });
    });
});

/**
 * #38302 end to end across the seam: the specs above stub the browser and the browser's own spec
 * has no chip, so neither alone proves that picking a folder, resetting and picking the same folder
 * again re-scopes the search. This one mounts the real `dot-host-folder-field` under the chip.
 */
describe('AddRelationshipsSiteChipComponent with the real folder browser', () => {
    let spectator: Spectator<AddRelationshipsSiteChipComponent>;
    const ROOT_ASSET_PATH = '//demo.dotcms.com/';
    const assetPath = signal(ROOT_ASSET_PATH);
    // Behaves like the real store: choosing a scope moves `assetPath`.
    const setScope = vi.fn((scope: { hostname: string; path?: string }) =>
        assetPath.set(`//${scope.hostname}${scope.path ?? '/'}`)
    );
    const level1Folder = TREE_SELECT_MOCK[0].children![0];

    const createComponent = createComponentFactory({
        component: AddRelationshipsSiteChipComponent,
        providers: [
            mockProvider(AddRelationshipsStore, {
                scopeLabel: () => 'demo.dotcms.com',
                assetPath,
                setScope
            }),
            mockProvider(DotBrowsingService, {
                getSitesPage: vi.fn(() =>
                    of({
                        sites: TREE_SELECT_SITES_MOCK,
                        pagination: {
                            currentPage: 1,
                            perPage: 40,
                            totalEntries: TREE_SELECT_SITES_MOCK.length
                        }
                    })
                ),
                resolveSiteByHostname: vi.fn((hostname: string) =>
                    of(TREE_SELECT_SITES_MOCK.find((site) => site.label === hostname) ?? null)
                ),
                buildTreeByPaths: vi.fn(() =>
                    of({ node: null, tree: { path: '', folders: [] }, pagination: undefined })
                ),
                getCurrentSiteAsTreeNodeItem: vi.fn()
            }),
            mockProvider(DotHttpErrorManagerService),
            mockProvider(Clipboard),
            { provide: DotMessageService, useValue: new MockDotMessageService({}) }
        ]
    });

    /** The real folder browser the chip renders; fails the test if it is not there. */
    const queryBrowser = (): DotHostFolderFieldComponent => {
        const browser = spectator.query(DotHostFolderFieldComponent);
        if (!browser) {
            throw new Error('The chip did not render dot-host-folder-field');
        }

        return browser;
    };

    /** What the browser's Select button does with a folder the editor highlighted. */
    const chooseLevel1Folder = () => {
        const browser = queryBrowser();
        browser.store.setPendingNode(level1Folder);
        browser.store.commit();
        spectator.detectChanges();
    };

    /** What "Reset" does to the scope, through the store's `reset()`. */
    const resetDialog = () => {
        assetPath.set(ROOT_ASSET_PATH);
        spectator.detectChanges();
    };

    beforeEach(() => {
        assetPath.set(ROOT_ASSET_PATH);
        setScope.mockClear();
        spectator = createComponent();
        spectator.detectChanges();
    });

    it('re-scopes to the same folder after each reset', () => {
        for (let round = 0; round < 3; round++) {
            chooseLevel1Folder();
            resetDialog();
        }

        expect(setScope).toHaveBeenCalledTimes(3);
        expect(setScope).toHaveBeenLastCalledWith({
            hostname: 'demo.dotcms.com',
            path: '/level1/'
        });
    });

    it('moves the browser back to the site root on reset', () => {
        chooseLevel1Folder();

        resetDialog();

        expect(queryBrowser().store.pathToSave()).toBe('demo.dotcms.com:/');
    });
});
