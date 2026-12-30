import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { Component, forwardRef, Input } from '@angular/core';
import {
    ControlValueAccessor,
    NG_VALUE_ACCESSOR,
    NgControl,
    ReactiveFormsModule,
    UntypedFormControl,
    UntypedFormGroup
} from '@angular/forms';
import { By } from '@angular/platform-browser';

import { MessageModule } from 'primeng/message';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSClazzes, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotMessagePipe, DotSafeHtmlPipe } from '@dotcms/ui';
import {
    createFakeCheckboxField,
    createFakeCustomField,
    createFakeMultiSelectField,
    dotcmsContentTypeFieldBasicMock,
    MockDotMessageService
} from '@dotcms/utils-testing';

import { ValuesPropertyComponent } from './index';

import { DotFieldHelperComponent } from '../../../../../../../../view/components/dot-field-helper/dot-field-helper.component';
import { validateOptionValuesWithoutComma } from '../../../service/validators';

@Component({
    selector: 'dot-field-validation-message',
    template: '',
    standalone: false
})
class TestFieldValidationMessageComponent {
    @Input() field: NgControl;
    @Input() message: string;
}

@Component({
    selector: 'dot-textarea-content',
    template: '',
    standalone: false,
    providers: [
        {
            multi: true,
            provide: NG_VALUE_ACCESSOR,
            useExisting: forwardRef(() => DotTextareaContentMockComponent)
        }
    ]
})
class DotTextareaContentMockComponent implements ControlValueAccessor {
    @Input() show: string[];
    @Input() height: string;

    propagateChange = (_: unknown) => {
        //
    };

    registerOnChange(fn: () => void): void {
        this.propagateChange = fn;
    }

    registerOnTouched(): void {
        //
    }

    writeValue(): void {
        // no-op
    }
}

describe('ValuesPropertyComponent', () => {
    let spectator: Spectator<ValuesPropertyComponent>;

    const messageServiceMock = new MockDotMessageService({
        'Validation-RegEx': 'Validation-RegEx',
        'contenttypes.field.properties.value.error.comma':
            'Option values cannot contain commas: {0}.',
        'contenttypes.field.properties.value.warning.comma':
            'These saved option values contain a comma: {0}.'
    });

    const defaultGroup = new UntypedFormGroup({
        values: new UntypedFormControl('')
    });

    const defaultProperty = {
        name: 'values',
        value: 'value',
        field: { ...dotcmsContentTypeFieldBasicMock }
    };

    const createComponent = createComponentFactory({
        component: ValuesPropertyComponent,
        declarations: [TestFieldValidationMessageComponent, DotTextareaContentMockComponent],
        imports: [
            ReactiveFormsModule,
            DotFieldHelperComponent,
            DotSafeHtmlPipe,
            DotMessagePipe,
            MessageModule
        ],
        providers: [{ provide: DotMessageService, useValue: messageServiceMock }]
    });

    beforeEach(() => {
        spectator = createComponent({ detectChanges: false });
        spectator.component.group = defaultGroup;
        spectator.component.property = defaultProperty;
        spectator.component.helpText = 'Helper Text';
        spectator.detectChanges();
    });

    it('should have a form', () => {
        const group = new UntypedFormGroup({
            values: new UntypedFormControl('')
        });
        spectator.component.group = group;
        spectator.detectChanges();
        const divForm = spectator.query('div.flex.flex-col');
        expect(divForm).toBeTruthy();
        expect(spectator.component.group).toEqual(group);
    });

    it('should have a field-message', () => {
        const fieldValidationMessage = spectator.debugElement.query(
            By.css('dot-field-validation-message')
        );
        expect(fieldValidationMessage).toBeTruthy();
        expect(fieldValidationMessage.componentInstance.field).toBe(
            spectator.component.group.controls['values']
        );
    });

    it('should have value field', () => {
        const valueField = spectator.query('dot-textarea-content');
        expect(valueField).toBeTruthy();
    });

    it('should have value component with the right options', () => {
        expect(spectator.component.value?.show).toEqual(['code']);
        expect(spectator.component.value?.height).toBe('15.7rem');
    });

    describe('option value with a comma', () => {
        beforeEach(() => {
            spectator.component.group = new UntypedFormGroup({
                values: new UntypedFormControl('', [validateOptionValuesWithoutComma()])
            });
            spectator.detectChanges();
        });

        it('should name the offending options instead of the required message', () => {
            spectator.component.group.controls['values'].setValue(
                'Science|science, math\r\nArt|art\r\nHealth, Nutrition'
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('values-comma-error'))).toHaveText(
                'Option values cannot contain commas: "Science|science, math", "Health, Nutrition".'
            );
            expect(spectator.query('dot-field-validation-message')).toBeNull();
        });

        it('should not show the comma error when the comma is only in the label', () => {
            spectator.component.group.controls['values'].setValue('Science, Math|science');
            spectator.detectChanges();

            expect(spectator.query(byTestId('values-comma-error'))).toBeNull();
            expect(spectator.query('dot-field-validation-message')).toBeTruthy();
        });
    });

    describe('saved option values with a comma', () => {
        const SAVED = 'Science, Math, and Computer Science\r\nArts|arts';

        const setup = (field: DotCMSContentTypeField, value: string, persisted?: string) => {
            spectator.component.property = { ...defaultProperty, field };
            spectator.component.group = new UntypedFormGroup({
                values: new UntypedFormControl(value, [validateOptionValuesWithoutComma(persisted)])
            });
            spectator.detectChanges();
        };

        it('should warn right away, while the options are unchanged, without blocking the save', () => {
            setup(createFakeMultiSelectField(), SAVED, SAVED);

            expect(spectator.query(byTestId('values-comma-warning'))).toHaveText(
                'These saved option values contain a comma: "Science, Math, and Computer Science".'
            );
            expect(spectator.query(byTestId('values-comma-error'))).toBeNull();
            expect(spectator.component.group.valid).toBe(true);
        });

        it('should warn for a Checkbox field too', () => {
            setup(createFakeCheckboxField(), SAVED, SAVED);

            expect(spectator.query(byTestId('values-comma-warning'))).toBeTruthy();
        });

        it('should replace the warning with the blocking error once the options are edited', () => {
            setup(createFakeMultiSelectField(), SAVED, SAVED);

            spectator.component.group.controls['values'].setValue(`${SAVED}\r\nHealth|health`);
            spectator.detectChanges();

            expect(spectator.query(byTestId('values-comma-warning'))).toBeNull();
            expect(spectator.query(byTestId('values-comma-error'))).toBeTruthy();
        });

        it('should not warn for field types whose values may contain commas', () => {
            setup(createFakeCustomField(), 'Hello, $name', 'Hello, $name');

            expect(spectator.query(byTestId('values-comma-warning'))).toBeNull();
        });
    });

    it('should show dot-helper for required clazz', () => {
        const helperSpectator = createComponent({ detectChanges: false });
        helperSpectator.component.group = defaultGroup;
        helperSpectator.component.property = {
            ...defaultProperty,
            field: {
                ...defaultProperty.field,
                clazz: 'com.dotcms.contenttype.model.field.ImmutableRadioField'
            }
        };
        helperSpectator.component.helpText = 'Helper Text';
        helperSpectator.detectChanges();

        const fieldHelper = helperSpectator.query('dot-field-helper');
        expect(fieldHelper).toBeTruthy();
    });

    it('should hide dot-helper except for required', () => {
        spectator.component.property = {
            ...defaultProperty,
            field: { ...defaultProperty.field, clazz: DotCMSClazzes.TEXT }
        };
        spectator.fixture.detectChanges(false);

        const fieldHelper = spectator.query('dot-field-helper');
        expect(fieldHelper).toBeNull();
    });
});
