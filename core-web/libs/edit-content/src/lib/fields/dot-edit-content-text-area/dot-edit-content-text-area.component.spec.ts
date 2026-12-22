import { byTestId, createHostFactory, SpectatorHost } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';

import { Select } from 'primeng/select';

import { DotLanguagesService, DotMessageService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotLanguageVariableSelectorComponent } from '@dotcms/ui';
import {
    createFakeContentlet,
    createFakeTextAreaField,
    DotLanguagesServiceMock,
    MockDotMessageService,
    monacoMock
} from '@dotcms/utils-testing';

import { DotEditContentTextAreaComponent } from './dot-edit-content-text-area.component';
import {
    AvailableEditorTextArea,
    TextAreaEditorOptions
} from './dot-edit-content-text-area.constants';

import { DotEditContentMonacoEditorControlComponent } from '../../shared/dot-edit-content-monaco-editor-control/dot-edit-content-monaco-editor-control.component';
import { DotEditContentStore } from '../../store/edit-content.store';
import { FormReadOnlyReason } from '../../store/features/form-editability/form-editability.feature';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
(global as any).monaco = monacoMock;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
(window as any).monaco = monacoMock;

const TEXT_AREA_FIELD_MOCK = createFakeTextAreaField({
    variable: 'someTextArea'
});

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

describe('DotEditContentTextAreaComponent', () => {
    let spectator: SpectatorHost<DotEditContentTextAreaComponent, MockFormComponent>;
    let textArea: Element;

    const createHost = createHostFactory({
        component: DotEditContentTextAreaComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        componentMocks: [
            DotLanguageVariableSelectorComponent,
            DotEditContentMonacoEditorControlComponent
        ],
        providers: [
            { provide: DotLanguagesService, useValue: new DotLanguagesServiceMock() },
            provideHttpClient(),
            provideHttpClientTesting(),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({})
            }
        ]
    });

    describe('editable state (#38724 R4, #38858)', () => {
        /**
         * The dropdown follows the store's `isFormEditable` (no permission, permission pending,
         * loading or saving). The language-variable selector is hidden only for a user without
         * permission (`readOnlyReason` 'no-permission'), so it doesn't flicker on every save.
         */
        const render = (
            isFormEditable: boolean,
            readOnlyReason: FormReadOnlyReason | null,
            controlDisabled = !isFormEditable
        ) => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl({
                                value: '',
                                disabled: controlDisabled
                            })
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: createFakeContentlet({ [TEXT_AREA_FIELD_MOCK.variable]: '' })
                    },
                    providers: [
                        {
                            provide: DotEditContentStore,
                            useValue: {
                                isFormEditable: signal(isFormEditable),
                                readOnlyReason: signal(readOnlyReason),
                                hasAttemptedSubmit: signal(false)
                            }
                        }
                    ]
                }
            );
            spectator.detectChanges();
        };

        it('should disable the dropdown and hide the language-variable selector without permission', () => {
            render(false, 'no-permission');

            expect(spectator.query(Select)?.disabled()).toBe(true);
            expect(spectator.query(DotLanguageVariableSelectorComponent)).toBeNull();
        });

        it('should disable the dropdown but keep the selector while saving', () => {
            render(false, null);

            expect(spectator.query(Select)?.disabled()).toBe(true);
            expect(spectator.query(DotLanguageVariableSelectorComponent)).toBeTruthy();
        });

        it('should disable the dropdown but keep the selector while permission is pending', () => {
            render(false, 'permissions-pending');

            expect(spectator.query(Select)?.disabled()).toBe(true);
            expect(spectator.query(DotLanguageVariableSelectorComponent)).toBeTruthy();
        });

        it('should enable the dropdown and show the selector when the form is editable', () => {
            render(true, null);

            expect(spectator.query(Select)?.disabled()).toBe(false);
            expect(spectator.query(DotLanguageVariableSelectorComponent)).toBeTruthy();
        });
    });

    describe('should have the variable as id', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl()
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: createFakeContentlet({
                            [TEXT_AREA_FIELD_MOCK.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
            textArea = spectator.query(byTestId(TEXT_AREA_FIELD_MOCK.variable));
        });

        it('should have the variable as id', () => {
            expect(textArea.getAttribute('id')).toBe(TEXT_AREA_FIELD_MOCK.variable);
        });

        it('should have min height as 9.375rem and resize as vertical', () => {
            expect(textArea).toHaveClass('min-h-37.5');
            expect(textArea).toHaveClass('resize-y');
            expect(textArea).toHaveClass('w-full');
        });

        it('should have editor selector dropdown', () => {
            const editorDropdown = spectator.query(byTestId('editor-selector'));
            expect(editorDropdown).toBeTruthy();
        });

        it('should have editor selector with correct options', () => {
            const dropdown = spectator.query(byTestId('editor-selector'));
            expect(dropdown).toBeTruthy();

            // Verify dropdown options
            const options = TextAreaEditorOptions;
            expect(options.length).toBe(2);
            expect(options).toEqual([
                { label: 'Plain Text', value: AvailableEditorTextArea.PlainText },
                { label: 'Code', value: AvailableEditorTextArea.Monaco }
            ]);
        });

        it('should have language variable selector component', () => {
            const languageVariableSelector = spectator.query(DotLanguageVariableSelectorComponent);
            expect(languageVariableSelector).toBeTruthy();
        });

        it('should change editor when dropdown value changes', () => {
            // Initial state
            expect(spectator.component.$displayedEditor()).toBe(AvailableEditorTextArea.PlainText);

            // Simulate editor change
            spectator.component.onEditorChange(AvailableEditorTextArea.Monaco);
            spectator.detectChanges();

            // Verify state change
            expect(spectator.component.$displayedEditor()).toBe(AvailableEditorTextArea.Monaco);
        });

        it('should update contentlet disabledWYSIWYG property when switching editors', () => {
            // Arrange: Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            spectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to Monaco editor
            spectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

            // Assert: Event should be emitted with updated array
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([
                `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
            ]);
        });

        it('should call onSelectLanguageVariable when language variable is selected', () => {
            // Spy on component method
            const spy = vi.spyOn(spectator.component, 'onSelectLanguageVariable');

            // Get language variable selector component
            const languageVariableSelector = spectator.query(DotLanguageVariableSelectorComponent);

            // Trigger onSelectLanguageVariable event
            const testVariable = '${languageVariable}';
            languageVariableSelector.onSelectLanguageVariable.emit(testVariable);

            // Verify method called with correct parameter
            expect(spy).toHaveBeenCalledWith(testVariable);
        });

        it('should switch to Monaco editor when user selects Code Editor option', () => {
            // Arrange: Spy on the method
            const spy = vi.spyOn(spectator.component, 'onEditorChange');

            // Act: Simulate user selecting Monaco editor from dropdown
            spectator.component.$selectedEditorDropdown.set(AvailableEditorTextArea.PlainText); // Initial state

            // Simulate onChange event without triggering detectChanges
            spectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

            // Assert: Method called and editor switched
            expect(spy).toHaveBeenCalledWith(AvailableEditorTextArea.Monaco);
            expect(spectator.component.$displayedEditor()).toBe(AvailableEditorTextArea.Monaco);
        });

        it('should handle inserting language variable when user selects it in plaintext mode', () => {
            // Mock the insertLanguageVariableInTextarea private method
            const insertLanguageVariableInTextareaMock = vi.fn();
            spectator.component['insertLanguageVariableInTextarea'] =
                insertLanguageVariableInTextareaMock;

            // Keep in PlainText mode
            spectator.component.$displayedEditor.set(AvailableEditorTextArea.PlainText);

            spectator.detectChanges();

            // Act: Simulate language variable selection
            const testVariable = '${testLanguageVariable}';
            spectator.component.onSelectLanguageVariable(testVariable);
            spectator.detectChanges();

            // Assert: Private method called with correct parameters
            expect(insertLanguageVariableInTextareaMock).toHaveBeenCalled();
            expect(insertLanguageVariableInTextareaMock.mock.calls[0][1]).toBe(testVariable);
        });

        it('should insert language variable into Monaco editor when in Monaco mode', () => {
            // Mock the insertLanguageVariableInMonaco private method
            const insertLanguageVariableInMonacoMock = vi.fn();
            spectator.component['insertLanguageVariableInMonaco'] =
                insertLanguageVariableInMonacoMock;

            // Switch to Monaco editor mode
            spectator.component.$displayedEditor.set(AvailableEditorTextArea.Monaco);

            // Act: Simulate language variable selection
            const testVariable = '${monacoTestVariable}';
            spectator.component.onSelectLanguageVariable(testVariable);

            // Assert: Private method called with correct parameter
            expect(insertLanguageVariableInMonacoMock).toHaveBeenCalledWith(testVariable);
        });
    });

    it('should preserve existing disabledWYSIWYG entries when updating editor', () => {
        // Arrange: Create a new spectator with existing disabledWYSIWYG entries
        const existingEntries = ['otherField', 'wysiwygField'];

        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                        disabledWYSIWYG: new FormControl(existingEntries)
                    }),
                    field: TEXT_AREA_FIELD_MOCK,
                    contentlet: createFakeContentlet({
                        disabledWYSIWYG: existingEntries,
                        [TEXT_AREA_FIELD_MOCK.variable]: ''
                    })
                }
            }
        );
        spectator.detectChanges();

        const disabledWYSIWYGChangeSpy = vi.fn();
        spectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

        // Act: Switch to Monaco editor
        spectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

        // Assert: Should preserve existing entries and add new one
        const expectedEntries = [
            ...existingEntries,
            `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
        ];
        expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith(expectedEntries);
    });

    it('should clear disabledWYSIWYG when switching back to PlainText editor', () => {
        // Arrange: Create a new spectator with Monaco editor as active

        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                        disabledWYSIWYG: new FormControl([
                            `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
                        ])
                    }),
                    field: TEXT_AREA_FIELD_MOCK,
                    contentlet: createFakeContentlet({
                        disabledWYSIWYG: [`${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`],
                        [TEXT_AREA_FIELD_MOCK.variable]: ''
                    })
                }
            }
        );
        spectator.detectChanges();

        const disabledWYSIWYGChangeSpy = vi.fn();
        spectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

        // Act: Switch back to PlainText editor
        spectator.component.onEditorChange(AvailableEditorTextArea.PlainText);

        // Assert: Should clear disabledWYSIWYG
        expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([]);
    });

    it('should handle contentlet without disabledWYSIWYG property gracefully', () => {
        // Arrange: Create a new spectator with contentlet without disabledWYSIWYG property
        const contentletWithoutProperty = createFakeContentlet({
            [TEXT_AREA_FIELD_MOCK.variable]: ''
        });
        // Explicitly remove the property to simulate real scenarios
        delete contentletWithoutProperty.disabledWYSIWYG;

        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [TEXT_AREA_FIELD_MOCK.variable]: new FormControl()
                    }),
                    field: TEXT_AREA_FIELD_MOCK,
                    contentlet: contentletWithoutProperty
                }
            }
        );
        spectator.detectChanges();

        const disabledWYSIWYGChangeSpy = vi.fn();
        spectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

        // Act: Switch to Monaco editor
        spectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

        // Assert: Should emit the new disabledWYSIWYG value
        expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([
            `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
        ]);
    });

    describe('disabledWYSIWYGChange', () => {
        it('should emit disabledWYSIWYGChange when switching from PlainText to Monaco editor', () => {
            // Arrange: Create a contentlet with empty content and no disabled settings
            const contentletMock = createFakeContentlet({
                [TEXT_AREA_FIELD_MOCK.variable]: '',
                disabledWYSIWYG: []
            });

            const switchSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([])
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: contentletMock
                    }
                }
            );
            switchSpectator.detectChanges();

            // Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            switchSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to Monaco editor
            switchSpectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

            // Assert: disabledWYSIWYGChange should be emitted with field variable + @ToggleEditor
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([
                `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
            ]);
            expect(switchSpectator.component.$displayedEditor()).toBe(
                AvailableEditorTextArea.Monaco
            );
        });

        it('should emit disabledWYSIWYGChange when switching from Monaco back to PlainText editor', () => {
            // Arrange: Create a contentlet with Monaco editor already enabled
            const contentletMock = createFakeContentlet({
                [TEXT_AREA_FIELD_MOCK.variable]: '',
                disabledWYSIWYG: [`${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`]
            });

            const switchBackSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([
                                `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
                            ])
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: contentletMock
                    }
                }
            );
            switchBackSpectator.detectChanges();

            // Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            switchBackSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to PlainText editor
            switchBackSpectator.component.onEditorChange(AvailableEditorTextArea.PlainText);

            // Assert: disabledWYSIWYG should be cleared for PlainText
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([]);
            expect(switchBackSpectator.component.$displayedEditor()).toBe(
                AvailableEditorTextArea.PlainText
            );
        });

        it('should correctly initialize with Monaco editor when contentlet has preference set', () => {
            // Arrange: Contentlet with Monaco editor preference already set
            const contentletWithMonaco = createFakeContentlet({
                [TEXT_AREA_FIELD_MOCK.variable]: '',
                disabledWYSIWYG: [`${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`]
            });

            const initSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([
                                `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
                            ])
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: contentletWithMonaco
                    }
                }
            );
            initSpectator.detectChanges();

            // Assert: Should initialize with Monaco editor
            expect(initSpectator.component.$contentEditorUsed()).toBe(
                AvailableEditorTextArea.Monaco
            );
            expect(initSpectator.component.$displayedEditor()).toBe(AvailableEditorTextArea.Monaco);
            expect(initSpectator.component.$selectedEditorDropdown()).toBe(
                AvailableEditorTextArea.Monaco
            );
        });

        it('should preserve other field entries when updating current field editor preference', () => {
            // Arrange: Contentlet with existing entries for other fields
            const contentletMock = createFakeContentlet({
                [TEXT_AREA_FIELD_MOCK.variable]: '',
                disabledWYSIWYG: ['otherField', 'wysiwygField']
            });

            const preserveSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl(['otherField', 'wysiwygField'])
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: contentletMock
                    }
                }
            );
            preserveSpectator.detectChanges();

            // Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            preserveSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to Monaco editor for current field
            preserveSpectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

            // Assert: Should preserve other entries and add current field with @ToggleEditor suffix
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([
                'otherField',
                'wysiwygField',
                `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
            ]);
        });

        it('should handle smooth editor switching workflow without conflicts', () => {
            // Arrange: Start with clean contentlet
            const contentletEmpty = createFakeContentlet({
                [TEXT_AREA_FIELD_MOCK.variable]: '',
                disabledWYSIWYG: []
            });

            const workflowSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([])
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: contentletEmpty
                    }
                }
            );
            workflowSpectator.detectChanges();

            const disabledWYSIWYGChangeSpy = vi.fn();
            workflowSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act 1: Switch to Monaco
            workflowSpectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

            // Assert 1: Monaco active
            expect(workflowSpectator.component.$displayedEditor()).toBe(
                AvailableEditorTextArea.Monaco
            );
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([
                `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
            ]);

            // Act 2: Switch back to PlainText
            workflowSpectator.component.onEditorChange(AvailableEditorTextArea.PlainText);

            // Assert 2: PlainText active and preferences cleared
            expect(workflowSpectator.component.$displayedEditor()).toBe(
                AvailableEditorTextArea.PlainText
            );
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([]);
        });

        it('should handle contentlet without disabledWYSIWYG property', () => {
            // Arrange: Create a contentlet without disabledWYSIWYG property
            const contentletMock = createFakeContentlet({
                [TEXT_AREA_FIELD_MOCK.variable]: ''
            });
            // Explicitly remove the property to simulate real scenarios
            delete contentletMock.disabledWYSIWYG;

            const noPropertySpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-text-area [field]="field" [contentlet]="contentlet"/>
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [TEXT_AREA_FIELD_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([])
                        }),
                        field: TEXT_AREA_FIELD_MOCK,
                        contentlet: contentletMock
                    }
                }
            );
            noPropertySpectator.detectChanges();

            // Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            noPropertySpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to Monaco editor
            noPropertySpectator.component.onEditorChange(AvailableEditorTextArea.Monaco);

            // Assert: disabledWYSIWYGChange should be emitted with new entry
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([
                `${TEXT_AREA_FIELD_MOCK.variable}@ToggleEditor`
            ]);
            expect(noPropertySpectator.component.$displayedEditor()).toBe(
                AvailableEditorTextArea.Monaco
            );
        });
    });
});

/**
 * T-11 / AC-211 — Text Area gains the hint and required-error slot.
 *
 * This is the ONLY new behaviour in either PR. Contrary to #37464's gap list — which names Category
 * and File, both of which already have a slot — Text Area's template carries no
 * `dot-card-field-footer` at all. A Text Area hint has never been visible, and an empty required
 * Text Area blocks the save without saying why.
 *
 * So these fail today for a reason no other field's tests do: the element does not exist.
 */
describe('DotEditContentTextAreaComponent — hint and required error', () => {
    let spectator: SpectatorHost<DotEditContentTextAreaComponent, MockFormComponent>;

    const submitted = signal(false);

    const createHost = createHostFactory({
        component: DotEditContentTextAreaComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        componentMocks: [
            DotLanguageVariableSelectorComponent,
            DotEditContentMonacoEditorControlComponent
        ],
        providers: [
            { provide: DotEditContentStore, useValue: { hasAttemptedSubmit: submitted } },
            { provide: DotLanguagesService, useValue: new DotLanguagesServiceMock() },
            provideHttpClient(),
            provideHttpClientTesting(),
            { provide: DotMessageService, useValue: new MockDotMessageService({}) }
        ]
    });

    const render = (field: DotCMSContentTypeField) => {
        const control = new FormControl('', field.required ? [Validators.required] : []);
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-text-area [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({ [field.variable]: control }),
                    field,
                    contentlet: createFakeContentlet({ [field.variable]: '' })
                }
            }
        );
        spectator.detectChanges();

        return control;
    };

    beforeEach(() => submitted.set(false));

    it('should render its hint, which it never has today', () => {
        render({ ...TEXT_AREA_FIELD_MOCK, hint: 'Keep it under 200 characters' });

        expect(spectator.query('.p-field-hint')?.textContent.trim()).toBe(
            'Keep it under 200 characters'
        );
    });

    it('should show the required message after a save attempt', () => {
        render({ ...TEXT_AREA_FIELD_MOCK, required: true });
        submitted.set(true);
        spectator.detectChanges();

        expect(spectator.query('.p-field-error')).toBeTruthy();
    });

    it('should not show the required message on blur alone', () => {
        const control = render({ ...TEXT_AREA_FIELD_MOCK, required: true });

        control.markAsTouched();
        spectator.detectChanges();

        expect(spectator.query('.p-field-error')).toBeNull();
    });

    // createFakeBaseField() defaults hint to a faker sentence, so `hint: ''` has to be explicit.
    it('should render neither when the field has no hint and no error', () => {
        render({ ...TEXT_AREA_FIELD_MOCK, hint: '' });

        expect(spectator.query('.p-field-hint')).toBeNull();
        expect(spectator.query('.p-field-error')).toBeNull();
    });
});
