import { SpectatorHost, byTestId, createHostFactory } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { MultiSelect, MultiSelectItem } from 'primeng/multiselect';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { createFakeContentlet, MockDotMessageService } from '@dotcms/utils-testing';

import { DotEditContentMultiSelectFieldComponent } from './dot-edit-content-multi-select-field.component';

import { MULTI_SELECT_FIELD_MOCK } from '../../utils/mocks';

@Component({
    standalone: false,
    selector: 'dot-custom-host',
    template: ''
})
export class MockFormComponent {
    // Host Props
    formGroup: FormGroup;
    field: DotCMSContentTypeField;
    contentlet: DotCMSContentlet;
}

// https://jestjs.io/docs/manual-mocks#mocking-methods-which-are-not-implemented-in-jsdom
Object.defineProperty(window, 'matchMedia', {
    writable: true,
    value: vi.fn().mockImplementation((query) => ({
        matches: false,
        media: query,
        onchange: null,
        addListener: vi.fn(), // deprecated
        removeListener: vi.fn(), // deprecated
        addEventListener: vi.fn(),
        removeEventListener: vi.fn(),
        dispatchEvent: vi.fn()
    }))
});

describe('DotEditContentMultiselectFieldComponent', () => {
    let spectator: SpectatorHost<DotEditContentMultiSelectFieldComponent, MockFormComponent>;

    const createHost = createHostFactory({
        component: DotEditContentMultiSelectFieldComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false
    });

    describe('test with value', () => {
        it('should render the options selected if the form have value', () => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-multi-select-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [MULTI_SELECT_FIELD_MOCK.variable]: new FormControl(['one', 'two'])
                        }),
                        field: MULTI_SELECT_FIELD_MOCK,
                        contentlet: createFakeContentlet({
                            [MULTI_SELECT_FIELD_MOCK.variable]: ['one', 'two']
                        })
                    }
                }
            );
            spectator.detectChanges();

            spectator.query(MultiSelect).show();
            spectator.detectChanges();

            const options = spectator.component.$options();

            spectator.queryAll('.p-multiselect-item').forEach((item, index) => {
                expect(item.textContent).toBe(options[index].label);
            });
        });
    });

    describe('test without value', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-multi-select-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [MULTI_SELECT_FIELD_MOCK.variable]: new FormControl()
                        }),
                        field: MULTI_SELECT_FIELD_MOCK,
                        contentlet: createFakeContentlet({
                            [MULTI_SELECT_FIELD_MOCK.variable]: ['one', 'two']
                        })
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should render no options selected', () => {
            expect(spectator.query(MultiSelect).valuesAsString).toEqual(undefined);
        });

        it('should render options', () => {
            spectator.query(MultiSelect).show();
            spectator.detectChanges();

            const multiSelectItems = spectator.queryAll(MultiSelectItem);
            expect(multiSelectItems.length).toBe(2);
            expect(multiSelectItems[0].label).toBe('one');
        });
    });

    it('should set the key/value the same when bad formatting options passed', () => {
        const MULTI_SELECT_FIELD_MOCK_WITHOUT_VALUE_AND_LABEL = {
            ...MULTI_SELECT_FIELD_MOCK,
            values: 'one'
        };
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-multi-select-field [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [MULTI_SELECT_FIELD_MOCK_WITHOUT_VALUE_AND_LABEL.variable]:
                            new FormControl()
                    }),
                    field: MULTI_SELECT_FIELD_MOCK_WITHOUT_VALUE_AND_LABEL,
                    contentlet: createFakeContentlet({
                        [MULTI_SELECT_FIELD_MOCK_WITHOUT_VALUE_AND_LABEL.variable]: ['one', 'two']
                    })
                }
            }
        );
        spectator.detectChanges();

        const expectedList = [
            {
                label: 'one',
                value: 'one'
            }
        ];
        expect(spectator.query(MultiSelect).options).toEqual(expectedList);
    });
});

describe('DotEditContentMultiselectFieldComponent — option values with commas', () => {
    let spectator: SpectatorHost<DotEditContentMultiSelectFieldComponent, MockFormComponent>;

    const createHost = createHostFactory({
        component: DotEditContentMultiSelectFieldComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'dot.edit.content.form.field.option.values.comma': 'Unsupported values: {0}'
                })
            }
        ]
    });

    const setup = (values: string, selected: string[] | null) => {
        const field = { ...MULTI_SELECT_FIELD_MOCK, values };

        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-multi-select-field [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [field.variable]: new FormControl(selected)
                    }),
                    field,
                    contentlet: createFakeContentlet({ [field.variable]: selected })
                }
            }
        );
        spectator.detectChanges();
    };

    it('should warn and name the options whose value contains a comma', () => {
        setup('Science, Math, and Computer Science\r\nArts|arts', null);

        expect(spectator.query(byTestId('option-values-comma-warning'))).toHaveText(
            'Unsupported values: "Science, Math, and Computer Science"'
        );
    });

    it('should not warn when commas are only in the labels', () => {
        setup('Science, Math, and Computer Science|stem\r\nArts|arts', null);

        expect(spectator.query(byTestId('option-values-comma-warning'))).toBeNull();
    });

    it('should show a selected value that matches no option under its own text, not "null"', () => {
        setup('One|one\r\nTwo|two', ['one', 'Biology']);

        const multiSelect = spectator.query(MultiSelect);

        expect(multiSelect?.options).toContainEqual({ label: 'Biology', value: 'Biology' });
        expect(multiSelect?.label()).toBe('One, Biology');
        expect(multiSelect?.label()).not.toContain('null');
    });
});
