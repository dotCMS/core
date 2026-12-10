import { byTestId, createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';

import { ConfirmationService } from 'primeng/api';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { Select, SelectModule } from 'primeng/select';

import { DotPropertiesService, DotUploadFileService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotLanguageVariableSelectorComponent } from '@dotcms/ui';
import { DotMessagePipe, mockMatchMedia, monacoMock } from '@dotcms/utils-testing';

import { DotWysiwygTinymceComponent } from './components/dot-wysiwyg-tinymce/dot-wysiwyg-tinymce.component';
import {
    CONFIG_PATH,
    DotWysiwygTinymceService
} from './components/dot-wysiwyg-tinymce/service/dot-wysiwyg-tinymce.service';
import { DotEditContentWYSIWYGFieldComponent } from './dot-edit-content-wysiwyg-field.component';
import {
    AvailableEditor,
    DEFAULT_EDITOR,
    EditorOptions
} from './dot-edit-content-wysiwyg-field.constant';
import { DotWysiwygPluginService } from './dot-wysiwyg-plugin/dot-wysiwyg-plugin.service';
import { DEFAULT_IMAGE_URL_PATTERN } from './dot-wysiwyg-plugin/utils/editor.utils';
import {
    WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT,
    WYSIWYG_MOCK
} from './mocks/dot-edit-content-wysiwyg-field.mock';

import { DotEditContentMonacoEditorControlComponent } from '../../shared/dot-edit-content-monaco-editor-control/dot-edit-content-monaco-editor-control.component';
import { DotEditContentStore } from '../../store/edit-content.store';
import { FormReadOnlyReason } from '../../store/features/form-editability/form-editability.feature';
import { expectFieldLoading, mockAnimationFrames } from '../shared/testing/field-loading.testing';

const mockScrollIntoView = () => {
    Element.prototype.scrollIntoView = vi.fn();
};

const mockSystemWideConfig = { systemWideOption: 'value' };

// eslint-disable-next-line @typescript-eslint/no-explicit-any
(global as any).monaco = monacoMock;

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

describe('DotEditContentWYSIWYGFieldComponent', () => {
    let spectator: SpectatorHost<DotEditContentWYSIWYGFieldComponent, MockFormComponent>;

    const createHost = createHostFactory({
        component: DotEditContentWYSIWYGFieldComponent,
        host: MockFormComponent,
        imports: [
            ReactiveFormsModule,
            SelectModule,
            NoopAnimationsModule,
            ConfirmDialogModule,
            DotMessagePipe
        ],
        detectChanges: false,
        componentMocks: [
            DotWysiwygTinymceComponent,
            DotEditContentMonacoEditorControlComponent,
            DotLanguageVariableSelectorComponent
        ],
        providers: [
            mockProvider(DotWysiwygPluginService, {
                initializePlugins: vi.fn()
            }),
            mockProvider(DotWysiwygTinymceService, {
                getProps: () => of(mockSystemWideConfig)
            }),
            mockProvider(DotPropertiesService, {
                getKey: () => of(DEFAULT_IMAGE_URL_PATTERN)
            }),
            mockProvider(DotUploadFileService),
            provideHttpClient(),
            provideHttpClientTesting(),
            ConfirmationService
        ]
    });

    beforeEach(() => {
        // Needed for Dropdown PrimeNG to simulate a click and the overlay
        mockMatchMedia();
        mockScrollIntoView();
    });

    afterEach(() => {
        vi.resetAllMocks();
    });

    describe('should have the variable as id', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-wysiwyg-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [WYSIWYG_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([])
                        }),
                        field: WYSIWYG_MOCK,
                        contentlet: WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should render TinyMCE as default editor', () => {
            expect(DEFAULT_EDITOR).toBe(AvailableEditor.TinyMCE);

            expect(spectator.query(DotWysiwygTinymceComponent)).toBeTruthy();
            expect(spectator.query(DotEditContentMonacoEditorControlComponent)).toBeNull();
        });

        it('should render editor selection dropdown', () => {
            const select = spectator.query(Select);
            expect(select).toBeTruthy();
            expect(spectator.query(byTestId('editor-selector'))).toBeTruthy();
            expect(select.options).toEqual(EditorOptions);
            expect(select.options.length).toBe(EditorOptions.length);
        });

        it('should render editor selection dropdown and switch to Monaco editor when selected', () => {
            expect(spectator.query(DotWysiwygTinymceComponent)).toBeTruthy();
            expect(spectator.query(DotEditContentMonacoEditorControlComponent)).toBeNull();

            const onEditorChangeSpy = vi.spyOn(spectator.component, 'onEditorChange');

            // Trigger onChange event with Monaco editor option
            const monacoOption = EditorOptions.find((opt) => opt.value === AvailableEditor.Monaco);
            expect(monacoOption).toBeTruthy();

            spectator.triggerEventHandler(Select, 'onChange', { value: monacoOption.value });
            spectator.detectChanges();

            const content = spectator.component.$fieldContent();

            expect(content.length).toBe(0);
            expect(onEditorChangeSpy).toHaveBeenCalledWith(AvailableEditor.Monaco);
            expect(spectator.query(DotWysiwygTinymceComponent)).toBeNull();
            expect(spectator.query(DotEditContentMonacoEditorControlComponent)).toBeTruthy();
        });

        it('should render language variable selector', () => {
            expect(spectator.query(DotLanguageVariableSelectorComponent)).toBeTruthy();
        });

        it('should change editor when dropdown value changes', () => {
            // Initial state
            expect(spectator.component.$displayedEditor()).toBe(AvailableEditor.TinyMCE);

            // Simulate editor change
            spectator.component.onEditorChange(AvailableEditor.Monaco);
            spectator.detectChanges();

            // Verify state change
            expect(spectator.component.$displayedEditor()).toBe(AvailableEditor.Monaco);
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
                    <dot-edit-content-wysiwyg-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [WYSIWYG_MOCK.variable]: new FormControl({
                                value: null,
                                disabled: controlDisabled
                            }),
                            disabledWYSIWYG: new FormControl([])
                        }),
                        field: WYSIWYG_MOCK,
                        contentlet: WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT
                    },
                    providers: [
                        {
                            provide: DotEditContentStore,
                            useValue: {
                                setFieldLoading: vi.fn(),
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

        /**
         * Answers `/api/vtl/tinymceprops` (the editor's own service makes the request) and, since
         * TinyMCE never loads in jsdom, reports the editor ready as `onInit` would.
         */
        const initEditor = () => {
            spectator
                .inject(HttpTestingController)
                .match(`${CONFIG_PATH}/tinymceprops`)
                .forEach((request) => request.flush(mockSystemWideConfig));
            spectator.detectChanges();
            // The editor is ready once TinyMCE has initialised and painted (two frames later).
            const frames = mockAnimationFrames();
            try {
                spectator.query(DotWysiwygTinymceComponent)?.handleEditorInit({
                    editor: {
                        on: vi.fn(),
                        getDoc: () => document.implementation.createHTMLDocument('tinymce'),
                        execCommand: vi.fn(),
                        remove: vi.fn()
                    }
                });
                frames.run(2);
            } finally {
                frames.restore();
            }
            spectator.detectChanges();
        };

        it('should enable the dropdown and show the selector when the form is editable', () => {
            render(true, null);
            initEditor();

            expect(spectator.query(Select)?.disabled()).toBe(false);
            expect(spectator.query(DotLanguageVariableSelectorComponent)).toBeTruthy();
        });

        // #38884: the mode switch and the language variables wait for the editor's settings too.
        /** The `disabled` the field binds on the language variable selector. */
        const languageVariablesDisabled = () =>
            spectator.query(DotLanguageVariableSelectorComponent)?.$disabled();

        describe('while the editor loads its settings', () => {
            beforeEach(() => render(true, null));

            it('should disable the dropdown and the language variables', () => {
                expect(spectator.query(Select)?.disabled()).toBe(true);
                expect(languageVariablesDisabled()).toBe(true);
            });

            it('should mark the field busy', () => {
                expectFieldLoading(spectator, { busy: true, overlay: true });
            });

            it('should enable both, and stop being busy, once the editor is ready', () => {
                initEditor();

                expect(spectator.query(Select)?.disabled()).toBe(false);
                expect(languageVariablesDisabled()).toBe(false);
                expectFieldLoading(spectator, { busy: false, overlay: true });
            });
        });

        // #38884 AC7: a failed settings request never blocks the author.
        it('should say the default editor is in use, and stay usable, when its settings fail to load', () => {
            render(true, null);
            expect(spectator.query(byTestId('field-load-error'))).toBeNull();

            spectator
                .inject(HttpTestingController)
                .match(`${CONFIG_PATH}/tinymceprops`)
                .forEach((request) =>
                    request.flush(null, { status: 500, statusText: 'Server Error' })
                );
            spectator.detectChanges();
            initEditor();

            expect(spectator.query(byTestId('field-load-error'))).toHaveText(
                'dot.edit.content.field.loading.wysiwyg.error'
            );
            expectFieldLoading(spectator, { busy: false, overlay: true });
            expect(spectator.query(Select)?.disabled()).toBe(false);
        });

        it('should look like today when the editor is ready and the form is disabled', () => {
            render(false, null);
            initEditor();

            expect(spectator.query(Select)?.disabled()).toBe(true);
            expectFieldLoading(spectator, { busy: false, overlay: true });
        });
    });

    describe('disabledWYSIWYGChange', () => {
        it('should emit disabledWYSIWYGChange when switching from TinyMCE to Monaco editor', () => {
            // Arrange: Create a contentlet with empty content and no disabled settings
            const contentletMock = {
                ...WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT,
                [WYSIWYG_MOCK.variable]: '',
                disabledWYSIWYG: []
            } as DotCMSContentlet;

            const switchSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-wysiwyg-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [WYSIWYG_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([])
                        }),
                        field: WYSIWYG_MOCK,
                        contentlet: contentletMock
                    }
                }
            );
            switchSpectator.detectChanges();

            // Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            switchSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to Monaco editor (no content, so no confirmation dialog)
            switchSpectator.component.onEditorChange(AvailableEditor.Monaco);

            // Assert: disabledWYSIWYGChange should be emitted with field variable
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([WYSIWYG_MOCK.variable]);
            expect(switchSpectator.component.$displayedEditor()).toBe(AvailableEditor.Monaco);
        });

        it('should emit disabledWYSIWYGChange when switching from Monaco back to TinyMCE editor', () => {
            // Arrange: Create a contentlet with Monaco editor already enabled
            const contentletMock = {
                ...WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT,
                [WYSIWYG_MOCK.variable]: '',
                disabledWYSIWYG: [WYSIWYG_MOCK.variable]
            } as DotCMSContentlet;

            const switchBackSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-wysiwyg-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [WYSIWYG_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([WYSIWYG_MOCK.variable])
                        }),
                        field: WYSIWYG_MOCK,
                        contentlet: contentletMock
                    }
                }
            );
            switchBackSpectator.detectChanges();

            // Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            switchBackSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to TinyMCE editor (should work without confirmation)
            switchBackSpectator.component.onEditorChange(AvailableEditor.TinyMCE);

            // Assert: disabledWYSIWYG should be cleared for TinyMCE
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([]);
            expect(switchBackSpectator.component.$displayedEditor()).toBe(AvailableEditor.TinyMCE);
        });

        it('should correctly initialize with Monaco editor when contentlet has preference set', () => {
            // Arrange: Contentlet with Monaco editor preference already set
            const contentletWithMonaco = {
                ...WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT,
                disabledWYSIWYG: [WYSIWYG_MOCK.variable]
            } as DotCMSContentlet;

            const initSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-wysiwyg-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [WYSIWYG_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([WYSIWYG_MOCK.variable])
                        }),
                        field: WYSIWYG_MOCK,
                        contentlet: contentletWithMonaco
                    }
                }
            );
            initSpectator.detectChanges();

            // Assert: Should initialize with Monaco editor
            expect(initSpectator.component.$contentEditorUsed()).toBe(AvailableEditor.Monaco);
            expect(initSpectator.component.$displayedEditor()).toBe(AvailableEditor.Monaco);
            expect(initSpectator.component.$selectedEditorDropdown()).toBe(AvailableEditor.Monaco);
        });

        it('should preserve other field entries when updating current field editor preference', () => {
            // Arrange: Contentlet with existing entries for other fields
            const contentletMock = {
                ...WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT,
                [WYSIWYG_MOCK.variable]: '',
                disabledWYSIWYG: ['otherField', 'textAreaField@ToggleEditor']
            } as DotCMSContentlet;

            const preserveSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-wysiwyg-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [WYSIWYG_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([
                                'otherField',
                                'textAreaField@ToggleEditor'
                            ])
                        }),
                        field: WYSIWYG_MOCK,
                        contentlet: contentletMock
                    }
                }
            );
            preserveSpectator.detectChanges();

            // Spy on the output event
            const disabledWYSIWYGChangeSpy = vi.fn();
            preserveSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act: Switch to Monaco editor for current field
            preserveSpectator.component.onEditorChange(AvailableEditor.Monaco);

            // Assert: Should preserve other entries and add current field
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([
                'otherField',
                'textAreaField@ToggleEditor',
                WYSIWYG_MOCK.variable
            ]);
        });

        it('should handle smooth editor switching workflow without conflicts', () => {
            // Arrange: Start with clean contentlet
            const contentletEmpty = {
                ...WYSIWYG_FIELD_CONTENTLET_MOCK_NO_CONTENT,
                [WYSIWYG_MOCK.variable]: '',
                disabledWYSIWYG: []
            } as DotCMSContentlet;

            const workflowSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-wysiwyg-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [WYSIWYG_MOCK.variable]: new FormControl(),
                            disabledWYSIWYG: new FormControl([])
                        }),
                        field: WYSIWYG_MOCK,
                        contentlet: contentletEmpty
                    }
                }
            );
            workflowSpectator.detectChanges();

            const disabledWYSIWYGChangeSpy = vi.fn();
            workflowSpectator.output('disabledWYSIWYGChange').subscribe(disabledWYSIWYGChangeSpy);

            // Act 1: Switch to Monaco
            workflowSpectator.component.onEditorChange(AvailableEditor.Monaco);

            // Assert 1: Monaco active
            expect(workflowSpectator.component.$displayedEditor()).toBe(AvailableEditor.Monaco);
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([WYSIWYG_MOCK.variable]);

            // Act 2: Switch back to TinyMCE
            workflowSpectator.component.onEditorChange(AvailableEditor.TinyMCE);

            // Assert 2: TinyMCE active and preferences cleared
            expect(workflowSpectator.component.$displayedEditor()).toBe(AvailableEditor.TinyMCE);
            expect(disabledWYSIWYGChangeSpy).toHaveBeenCalledWith([]);
        });
    });
});
