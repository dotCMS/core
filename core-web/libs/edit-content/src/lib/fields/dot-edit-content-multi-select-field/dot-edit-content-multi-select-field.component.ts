import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { ControlContainer, ReactiveFormsModule } from '@angular/forms';

import { MessageModule } from 'primeng/message';
import { MultiSelectModule } from 'primeng/multiselect';

import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { getSingleSelectableFieldOptions } from '../../utils/functions.util';
import { getOptionValuesWithComma } from '../../utils/selectable-values.util';
import { DotCardFieldContentComponent } from '../dot-card-field/components/dot-card-field-content.component';
import { DotCardFieldFooterComponent } from '../dot-card-field/components/dot-card-field-footer.component';
import { DotCardFieldLabelComponent } from '../dot-card-field/components/dot-card-field-label/dot-card-field-label.component';
import { DotCardFieldComponent } from '../dot-card-field/dot-card-field.component';
import { BaseWrapperField } from '../shared/base-wrapper-field';
@Component({
    selector: 'dot-edit-content-multi-select-field',
    imports: [
        MultiSelectModule,
        ReactiveFormsModule,
        DotCardFieldComponent,
        DotCardFieldContentComponent,
        DotCardFieldFooterComponent,
        DotCardFieldLabelComponent,
        DotMessagePipe,
        MessageModule
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './dot-edit-content-multi-select-field.component.html',
    viewProviders: [
        {
            provide: ControlContainer,
            useFactory: () => inject(ControlContainer, { skipSelf: true })
        }
    ]
})
export class DotEditContentMultiSelectFieldComponent extends BaseWrapperField {
    /**
     * Input field DotCMSContentTypeField
     */
    $field = input.required<DotCMSContentTypeField>({ alias: 'field' });
    /**
     * Input contentlet DotCMSContentlet
     */
    $contentlet = input.required<DotCMSContentlet>({ alias: 'contentlet' });
    /**
     * Computed signal that holds the options for the multi select field.
     */
    $options = computed(() => {
        const field = this.$field();
        const options = getSingleSelectableFieldOptions(field.values || '', field.dataType);

        // A selected value that matches no option (removed from the Content Type, or left over
        // from an option with a comma in its value) would otherwise render as a "null" chip.
        // It is listed under its own text so the user can see it and remove it.
        this.$controlRevision();
        const selected: unknown = this.formControl?.value;

        if (!Array.isArray(selected)) {
            return options;
        }

        const known = new Set(options.map((option) => String(option.value)));
        const unmatched = selected
            .filter((value) => !known.has(String(value)))
            .map((value) => ({ label: String(value), value }));

        return [...options, ...unmatched];
    });

    /**
     * The field's option values that contain a comma, quoted and joined for the warning shown
     * under the field; empty when there are none. Commas separate the selected values, so such
     * options are not supported and the Content Type should be fixed.
     */
    $optionValuesWithComma = computed(() =>
        getOptionValuesWithComma(this.$field())
            .map((value) => `"${value}"`)
            .join(', ')
    );
}
