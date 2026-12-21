import { Component, ViewChild, ChangeDetectionStrategy } from '@angular/core';
import { UntypedFormGroup } from '@angular/forms';

import { DotTextareaContentComponent } from '../../../../../../../../view/components/_common/dot-textarea-content/dot-textarea-content.component';
import {
    OPTION_VALUE_WITH_COMMA_ERROR,
    OptionValueWithCommaError
} from '../../../service/validators';
import { FieldProperty } from '../field-properties.model';

@Component({
    selector: 'dot-values-property',
    templateUrl: './values-property.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    standalone: false
})
export class ValuesPropertyComponent {
    @ViewChild('value') value: DotTextareaContentComponent;
    property: FieldProperty;
    group: UntypedFormGroup;
    helpText: string;

    private validTextHelperClazz = [
        'com.dotcms.contenttype.model.field.ImmutableRadioField',
        'com.dotcms.contenttype.model.field.ImmutableCheckboxField',
        'com.dotcms.contenttype.model.field.ImmutableMultiSelectField',
        'com.dotcms.contenttype.model.field.ImmutableSelectField'
    ];

    /**
     * Checks if helper should show, based on the clazz property.
     *
     * @returns {Boolean}
     * @memberof ValuesPropertyComponent
     */
    isValidHelperClass(): boolean {
        return this.validTextHelperClazz.includes(this.property.field.clazz);
    }

    /**
     * Returns the options whose stored value contains a comma, quoted and joined so they can be
     * named in the error message, or `null` when the options have no such error.
     *
     * @returns {string | null}
     * @memberof ValuesPropertyComponent
     */
    getOptionsWithComma(): string | null {
        const error: OptionValueWithCommaError | undefined =
            this.group.controls[this.property.name]?.errors?.[OPTION_VALUE_WITH_COMMA_ERROR];

        return error ? error.options.map((option) => `"${option}"`).join(', ') : null;
    }
}
