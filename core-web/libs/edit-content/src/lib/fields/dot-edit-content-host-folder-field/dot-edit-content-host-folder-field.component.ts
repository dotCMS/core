import {
    ChangeDetectionStrategy,
    Component,
    computed,
    inject,
    input,
    viewChild
} from '@angular/core';
import { ReactiveFormsModule, FormsModule, ControlContainer } from '@angular/forms';

import { TreeSelectModule } from 'primeng/treeselect';

import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotHostFolderFieldComponent } from './components/host-folder-field/host-folder-field.component';

import { DotCardFieldContentComponent } from '../dot-card-field/components/dot-card-field-content.component';
import { DotCardFieldFooterComponent } from '../dot-card-field/components/dot-card-field-footer.component';
import { DotCardFieldLabelComponent } from '../dot-card-field/components/dot-card-field-label/dot-card-field-label.component';
import { DotFieldLoadingStatusComponent } from '../dot-card-field/components/dot-field-loading-status/dot-field-loading-status.component';
import { DotCardFieldComponent } from '../dot-card-field/dot-card-field.component';
import { BaseWrapperField } from '../shared/base-wrapper-field';

/**
 * Component for editing content site or folder field.
 *
 * @export
 * @class DotEditContentHostFolderFieldComponent
 */
@Component({
    selector: 'dot-edit-content-host-folder-field',
    imports: [
        TreeSelectModule,
        ReactiveFormsModule,
        FormsModule,
        DotCardFieldComponent,
        DotCardFieldContentComponent,
        DotCardFieldFooterComponent,
        DotCardFieldLabelComponent,
        DotHostFolderFieldComponent,
        DotFieldLoadingStatusComponent,
        DotMessagePipe
    ],
    templateUrl: './dot-edit-content-host-folder-field.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    viewProviders: [
        {
            provide: ControlContainer,
            useFactory: () => inject(ControlContainer, { skipSelf: true })
        }
    ]
})
export class DotEditContentHostFolderFieldComponent extends BaseWrapperField {
    /**
     * A signal that holds the field.
     * It is used to display the field in the component.
     */
    $field = input.required<DotCMSContentTypeField>({ alias: 'field' });
    /**
     * A signal that holds the contentlet.
     * It is used to display the contentlet in the component.
     */
    $contentlet = input.required<DotCMSContentlet>({ alias: 'contentlet' });

    /** The site/folder picker, which owns the sites and folders requests. */
    protected readonly $hostFolderField = viewChild(DotHostFolderFieldComponent);

    /**
     * Whether the sites and folders the field needs are still loading (#38884). Applies to new
     * content too: a required field preselects the current site, which needs the same requests.
     */
    protected readonly $isLoading = computed(() => this.$hostFolderField()?.$isLoading() ?? false);
}
