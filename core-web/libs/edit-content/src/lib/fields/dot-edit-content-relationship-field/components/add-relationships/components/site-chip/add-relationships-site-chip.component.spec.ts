import { Spectator, createComponentFactory, mockProvider } from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { signal } from '@angular/core';

import { AddRelationshipsSiteChipComponent } from './add-relationships-site-chip.component';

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
