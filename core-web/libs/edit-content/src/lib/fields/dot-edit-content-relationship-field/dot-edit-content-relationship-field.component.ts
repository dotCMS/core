import {
    ChangeDetectionStrategy,
    Component,
    computed,
    CUSTOM_ELEMENTS_SCHEMA,
    inject,
    input,
    viewChild
} from '@angular/core';
import { ControlContainer, ReactiveFormsModule } from '@angular/forms';

import { ContentTypeRelationshipField, DotCMSContentlet } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotRelationshipFieldComponent } from './components/dot-relationship-field/dot-relationship-field.component';

import { DotCardFieldContentComponent } from '../dot-card-field/components/dot-card-field-content.component';
import { DotCardFieldFooterComponent } from '../dot-card-field/components/dot-card-field-footer.component';
import { DotCardFieldLabelComponent } from '../dot-card-field/components/dot-card-field-label/dot-card-field-label.component';
import { DotFieldLoadingStatusComponent } from '../dot-card-field/components/dot-field-loading-status/dot-field-loading-status.component';
import { DotCardFieldComponent } from '../dot-card-field/dot-card-field.component';
import { BaseWrapperField } from '../shared/base-wrapper-field';

@Component({
    selector: 'dot-edit-content-relationship-field',
    imports: [
        ReactiveFormsModule,
        DotCardFieldComponent,
        DotCardFieldContentComponent,
        DotCardFieldFooterComponent,
        DotCardFieldLabelComponent,
        DotRelationshipFieldComponent,
        DotFieldLoadingStatusComponent,
        DotMessagePipe
    ],
    templateUrl: './dot-edit-content-relationship-field.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    schemas: [CUSTOM_ELEMENTS_SCHEMA],
    viewProviders: [
        {
            provide: ControlContainer,
            useFactory: () => inject(ControlContainer, { skipSelf: true })
        }
    ]
})
export class DotEditContentRelationshipFieldComponent extends BaseWrapperField<ContentTypeRelationshipField> {
    /**
     * DotCMS Content Type Field
     *
     * @memberof DotEditContentFileFieldComponent
     */
    $field = input.required<ContentTypeRelationshipField>({ alias: 'field' });

    /**
     * DotCMS Contentlet
     *
     * @memberof DotEditContentRelationshipFieldComponent
     */
    $contentlet = input.required<DotCMSContentlet>({ alias: 'contentlet' });

    /** The relationship table, which owns the request for the related items. */
    protected readonly $relationshipField = viewChild(DotRelationshipFieldComponent);

    /**
     * Whether the stored related items are still loading (#38884): the field is busy and its
     * table shows skeleton rows. False for new content, which has nothing to load.
     */
    protected readonly $isLoading = computed(
        () => this.$relationshipField()?.$isLoading() ?? false
    );
}
