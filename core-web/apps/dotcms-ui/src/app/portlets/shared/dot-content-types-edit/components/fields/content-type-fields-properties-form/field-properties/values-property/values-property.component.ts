import { Component, ViewChild, ChangeDetectionStrategy } from '@angular/core';
import { UntypedFormGroup } from '@angular/forms';

import { DotTextareaContentComponent } from '../../../../../../../../view/components/_common/dot-textarea-content/dot-textarea-content.component';
import {
    COMMA_SEPARATED_OPTION_CLAZZES,
    getOptionLinesWithComma,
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

    /**
     * Returns the saved options whose stored value contains a comma, quoted and joined for the
     * warning shown as soon as the field is opened, or `null` when there is nothing to warn about.
     *
     * The validator skips options that are unchanged from what is saved, so a field created
     * before commas were rejected can still be saved with other edits. Those options are still
     * unsupported, so the user is warned right away instead of only after editing them; once they
     * are edited, the blocking error from {@link getOptionsWithComma} takes over.
     *
     * @returns {string | null}
     * @memberof ValuesPropertyComponent
     */
    getSavedOptionsWithComma(): string | null {
        if (
            !COMMA_SEPARATED_OPTION_CLAZZES.includes(this.property.field.clazz) ||
            this.getOptionsWithComma()
        ) {
            return null;
        }

        const value: unknown = this.group.controls[this.property.name]?.value;
        const options = getOptionLinesWithComma(typeof value === 'string' ? value : '');

        return options.length ? options.map((option) => `"${option}"`).join(', ') : null;
    }
}
