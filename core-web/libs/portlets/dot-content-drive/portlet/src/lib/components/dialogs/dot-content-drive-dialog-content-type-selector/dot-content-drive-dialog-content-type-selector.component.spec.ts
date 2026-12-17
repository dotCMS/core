import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator,
    SpyObject
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { signal } from '@angular/core';

import { DotESContentService, DotMessageService } from '@dotcms/data-access';
import {
    DotPaletteListStore,
    DotUvePaletteListComponent,
    DotUVEPaletteListTypes
} from '@dotcms/portlets/dot-ema/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotContentDriveDialogContentTypeSelectorComponent } from './dot-content-drive-dialog-content-type-selector.component';

import { DotContentDriveNavigationService } from '../../../shared/services/dot-content-drive-navigation.service';
import { DotContentDriveStore } from '../../../store/dot-content-drive.store';

const SELECTED_VARIABLE = 'Blog';

// Real signal: the component reads it in a computed, and a vi.fn cannot invalidate one.
const systemHostSelected = signal(false);

describe('DotContentDriveDialogContentTypeSelectorComponent', () => {
    let spectator: Spectator<DotContentDriveDialogContentTypeSelectorComponent>;
    let store: SpyObject<InstanceType<typeof DotContentDriveStore>>;
    let navigationService: SpyObject<DotContentDriveNavigationService>;

    const createComponent = createComponentFactory({
        component: DotContentDriveDialogContentTypeSelectorComponent,
        overrideComponents: [
            [
                DotContentDriveDialogContentTypeSelectorComponent,
                {
                    remove: { imports: [DotUvePaletteListComponent] },
                    add: { imports: [MockComponent(DotUvePaletteListComponent)] }
                }
            ]
        ],
        providers: [
            mockProvider(DotContentDriveStore, {
                closeDialog: vi.fn(),
                currentSite: vi
                    .fn()
                    .mockReturnValue({ hostname: 'demo.dotcms.com', identifier: 'site-1' }),
                path: vi.fn().mockReturnValue('/about-us/'),
                selectedNode: vi
                    .fn()
                    .mockReturnValue({ data: { type: 'folder', inode: 'inode-1' } }),
                $systemHostSelected: systemHostSelected
            }),
            mockProvider(DotContentDriveNavigationService, {
                createContent: vi.fn()
            }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({})
            }
        ],
        detectChanges: false
    });

    beforeEach(() => {
        spectator = createComponent();
        spectator.setInput('listType', DotUVEPaletteListTypes.ALL_CONTENT_TYPES);
        spectator.detectChanges();

        store = spectator.inject(DotContentDriveStore, true);
        navigationService = spectator.inject(DotContentDriveNavigationService, true);
    });

    afterEach(() => {
        vi.clearAllMocks();
    });

    describe('palette preferences', () => {
        // The picker shares the UVE palette's saved sort and favorites (spec FR-020): it provides
        // the palette store and its search service, and nothing that turns saving off.
        it('should provide only the palette store and the content search service', () => {
            const providedTokens = spectator.debugElement.providerTokens.filter(
                (token) => token !== DotContentDriveDialogContentTypeSelectorComponent
            );

            expect(providedTokens).toHaveLength(2);
            expect(providedTokens).toEqual(
                expect.arrayContaining([DotPaletteListStore, DotESContentService])
            );
        });
    });

    describe('palette list rendering', () => {
        it('should render the palette list in selection mode with the given listType', () => {
            // ng-mocks exposes signal inputs on the mocked instance as raw bound values.
            const paletteList = spectator.query(DotUvePaletteListComponent) as unknown as {
                $type: DotUVEPaletteListTypes;
                $selectionMode: boolean;
            };

            expect(paletteList).toBeTruthy();
            expect(paletteList.$type).toBe(DotUVEPaletteListTypes.ALL_CONTENT_TYPES);
            expect(paletteList.$selectionMode).toBe(true);
        });

        // Content Drive names both reasons a list can be empty: no types of that kind, or none
        // the user may use. UVE's own message offers a link to create types, which is no help here
        // (#38089, FR-014).
        it.each([
            DotUVEPaletteListTypes.ALL_CONTENT_TYPES,
            DotUVEPaletteListTypes.ALL_CONTENT,
            DotUVEPaletteListTypes.ALL_HTMLPAGE
        ])("should give the palette list Content Drive's empty message for %s", (listType) => {
            spectator.setInput('listType', listType);
            spectator.detectChanges();

            const paletteList = spectator.query(DotUvePaletteListComponent) as unknown as {
                $emptyMessage: { title: string; message: string };
            };

            expect(paletteList.$emptyMessage).toEqual(
                expect.objectContaining({
                    title: 'content-drive.dialog.content-type-selector.empty.title',
                    message: 'content-drive.dialog.content-type-selector.empty.message'
                })
            );
        });
    });

    describe('create on click', () => {
        // One click on a card creates: there is no confirm step (spec US1, FR-001). Where the new
        // content goes is the navigation service's call, shared with `createContent` links; the
        // picker only names the type.
        it('should close the dialog and create the clicked type when a card is chosen', () => {
            spectator.triggerEventHandler(
                DotUvePaletteListComponent,
                'selectContentType',
                SELECTED_VARIABLE
            );

            expect(store.closeDialog).toHaveBeenCalledTimes(1);
            expect(navigationService.createContent).toHaveBeenCalledTimes(1);
            expect(navigationService.createContent).toHaveBeenCalledWith(SELECTED_VARIABLE);
        });

        it('should not create anything until a card is chosen', () => {
            expect(navigationService.createContent).not.toHaveBeenCalled();
            expect(store.closeDialog).not.toHaveBeenCalled();
        });
    });

    describe('footer', () => {
        // The dialog closes from its X or Escape (FR-002, FR-003), so the picker has no footer.
        it('should not render a Create button', () => {
            expect(spectator.query(byTestId('content-type-selector-create'))).toBeNull();
        });

        it('should not render a Cancel button', () => {
            expect(spectator.query(byTestId('content-type-selector-cancel'))).toBeNull();
        });
    });
});
