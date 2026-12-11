import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';

import { DotESContentService } from '@dotcms/data-access';
import {
    DotPaletteListStore,
    DotUVEPaletteEmptyMessage,
    DotUvePaletteListComponent,
    DotUVEPaletteListTypes
} from '@dotcms/portlets/dot-ema/ui';

import { DotContentDriveNavigationService } from '../../../shared/services/dot-content-drive-navigation.service';
import { DotContentDriveStore } from '../../../store/dot-content-drive.store';

/**
 * Content Drive "New" dialog body: reuses the UVE palette list in selection mode to let
 * the user pick a content type. Clicking a card creates content of that type straight away;
 * there is no confirm step, and the dialog closes from its X or Escape.
 *
 * The base type(s) shown are encoded by the `listType` input (e.g. ALL_CONTENT_TYPES or a
 * single base type), set by the toolbar menu option that opened the dialog.
 */
@Component({
    selector: 'dot-content-drive-dialog-content-type-selector',
    imports: [DotUvePaletteListComponent],
    // DotPaletteListStore injects DotESContentService (not providedIn root); provide it here
    // since the store is created in this injector. In UVE it comes from the route providers.
    providers: [DotPaletteListStore, DotESContentService],
    templateUrl: './dot-content-drive-dialog-content-type-selector.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'flex min-h-0 flex-1 flex-col' }
})
export class DotContentDriveDialogContentTypeSelectorComponent {
    readonly #store = inject(DotContentDriveStore);
    readonly #navigationService = inject(DotContentDriveNavigationService);

    /** Palette list type that encodes which base type(s) to display. */
    $listType = input.required<DotUVEPaletteListTypes>({ alias: 'listType' });

    /**
     * Why the list can be empty here: no content types of the kind chosen, or none the user may
     * use. Replaces UVE's message, whose link to create content types is no help in Content Drive
     * (#38089, FR-014).
     */
    protected readonly emptyMessage: DotUVEPaletteEmptyMessage = {
        icon: 'pi pi-folder-open',
        title: 'content-drive.dialog.content-type-selector.empty.title',
        message: 'content-drive.dialog.content-type-selector.empty.message'
    };

    /**
     * Closes the picker and creates content of the clicked type in the folder Content Drive is
     * showing, which the navigation service names (shared with `createContent` links).
     *
     * @param variable The clicked content type's variable.
     */
    protected onSelect(variable: string): void {
        this.#store.closeDialog();
        this.#navigationService.createContent(variable);
    }
}
