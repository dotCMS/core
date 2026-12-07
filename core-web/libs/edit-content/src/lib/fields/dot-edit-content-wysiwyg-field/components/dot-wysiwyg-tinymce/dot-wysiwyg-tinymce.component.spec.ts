import { byTestId, createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { EditorComponent } from '@tinymce/tinymce-angular';
import { of, Subject } from 'rxjs';
import { Editor, RawEditorOptions } from 'tinymce';
import { vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, Provider } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { delay } from 'rxjs/operators';

import { DotUploadFileService } from '@dotcms/data-access';
import { DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { createFakeWYSIWYGField } from '@dotcms/utils-testing';

import { DotTinymceEditor, DotWysiwygTinymceComponent } from './dot-wysiwyg-tinymce.component';
import { DotWysiwygTinymceService } from './service/dot-wysiwyg-tinymce.service';

import {
    FIELD_INTERACTION_EVENT,
    FieldInteractionDetail
} from '../../../../models/dot-edit-content-form.interface';
import { FIELD_AUTHOR_EVENT_FILTER } from '../../../../utils/field-interaction.util';
import { DEFAULT_TINYMCE_CONFIG } from '../../dot-edit-content-wysiwyg-field.constant';
import { DotWysiwygPluginService } from '../../dot-wysiwyg-plugin/dot-wysiwyg-plugin.service';

const mockSystemWideConfig = { systemWideOption: 'value' };

@Component({
    standalone: false,
    selector: 'dot-custom-host',
    template: ''
})
export class MockFormComponent {
    // Host Props
    formGroup: FormGroup;
    field: DotCMSContentTypeField;
    hasError = false;
}

const WYSIWYG_MOCK = createFakeWYSIWYGField({
    values: '<p>HELLO</p>',
    variable: 'variable'
});

/** The editor TinyMCE hands to `onInit`, editing `doc` (its iframe's document). */
const fakeEditor = (
    doc: Document = document.implementation.createHTMLDocument('tinymce')
): DotTinymceEditor => ({
    on: vi.fn(),
    getDoc: () => doc,
    execCommand: vi.fn(),
    remove: vi.fn()
});

const HOST_TEMPLATE = `<form [formGroup]="formGroup">
    <dot-wysiwyg-tinymce [field]="field" [hasError]="hasError" />
</form>`;

describe('DotWysiwygTinymceComponent', () => {
    let spectator: SpectatorHost<DotWysiwygTinymceComponent, MockFormComponent>;
    let dotWysiwygPluginService: DotWysiwygPluginService;

    /**
     * `/api/vtl/tinymceprops` answers AFTER the first change detection, as it does in the
     * browser (TinyMCE is usually already loaded when the request goes out). A synchronous
     * `of(...)` would hand the component the config before the editor can initialise and hide
     * the race this component guards against; `null` is what the service emits on an error.
     */
    let props$: Subject<RawEditorOptions | null>;

    const createHost = createHostFactory({
        component: DotWysiwygTinymceComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        providers: [
            mockProvider(DotUploadFileService),
            provideHttpClient(),
            provideHttpClientTesting()
        ],
        componentProviders: [
            mockProvider(DotWysiwygPluginService),
            mockProvider(DotWysiwygTinymceService, {
                getProps: vi.fn().mockImplementation(() => props$)
            })
        ]
    });

    /** Renders the field; the system-wide config request is still pending afterwards. */
    const render = (field: DotCMSContentTypeField = WYSIWYG_MOCK, providers: Provider[] = []) => {
        spectator = createHost(HOST_TEMPLATE, {
            hostProps: {
                formGroup: new FormGroup({ [field.variable]: new FormControl() }),
                field,
                hasError: false
            },
            providers
        });
        spectator.detectChanges();
    };

    /** Lets `/api/vtl/tinymceprops` answer (an object, or `null` for a failed request). */
    const respond = (config: RawEditorOptions | null) => {
        props$.next(config);
        spectator.detectChanges();
    };

    beforeEach(() => {
        props$ = new Subject<RawEditorOptions | null>();
    });

    describe('system-wide config (/api/vtl/tinymceprops)', () => {
        it('should not create the editor until the system-wide config has answered', fakeAsync(() => {
            // The request answers 50ms after the editor would otherwise have initialised.
            spectator = createHost(HOST_TEMPLATE, {
                hostProps: {
                    formGroup: new FormGroup({ [WYSIWYG_MOCK.variable]: new FormControl() }),
                    field: WYSIWYG_MOCK,
                    hasError: false
                },
                providers: [
                    mockProvider(DotWysiwygTinymceService, {
                        getProps: vi.fn(() => of(mockSystemWideConfig).pipe(delay(50)))
                    })
                ]
            });
            spectator.detectChanges();

            // TinyMCE reads `init` once, so an editor created here would never see get.vtl.
            expect(spectator.query(EditorComponent)).toBeNull();

            tick(50);
            spectator.detectChanges();

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining(mockSystemWideConfig)
            );
        }));

        it('should create the editor with the system-wide options once they arrive', () => {
            render();

            expect(spectator.query(EditorComponent)).toBeNull();

            respond(mockSystemWideConfig);

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining({ ...DEFAULT_TINYMCE_CONFIG, ...mockSystemWideConfig })
            );
        });

        it('should still create the editor with the defaults when the request fails', () => {
            render();

            // The service maps a 404 (no get.vtl), 403 or 5xx to `null`.
            respond(null);

            const init = spectator.query(EditorComponent)?.init;

            expect(init).toEqual(expect.objectContaining(DEFAULT_TINYMCE_CONFIG));
            expect(init).not.toHaveProperty('systemWideOption');
        });

        it('should create the editor with the defaults when the request completes without answering (#38724 review)', () => {
            render();

            // A cancelled request completes with no value; the field must not wait forever.
            props$.complete();
            spectator.detectChanges();

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining(DEFAULT_TINYMCE_CONFIG)
            );
        });

        it('should cover the field with a loading overlay until TinyMCE has initialised', () => {
            render();

            // Config still pending: no editor yet, the overlay holds the field's place.
            expect(spectator.query(byTestId('wysiwyg-tinymce-loading'))).toBeTruthy();
            expect(spectator.query(EditorComponent)).toBeNull();

            respond(mockSystemWideConfig);

            // Editor created but TinyMCE has not initialised yet: the overlay stays.
            expect(spectator.query(EditorComponent)).toBeTruthy();
            expect(spectator.query(byTestId('wysiwyg-tinymce-loading'))).toBeTruthy();

            spectator.component.handleEditorInit({ editor: fakeEditor() });
            spectator.detectChanges();

            expect(spectator.query(byTestId('wysiwyg-tinymce-loading'))).toBeNull();
        });

        it('should keep the TinyMCE upgrade promotion off whatever the configs say', () => {
            // A dotCMS decision: neither get.vtl nor a tinymceprops field variable may show it.
            render({
                ...WYSIWYG_MOCK,
                fieldVariables: [
                    {
                        clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
                        fieldId: '1',
                        id: '1',
                        key: 'tinymceprops',
                        value: '{ "promotion": true }'
                    }
                ]
            });

            respond({ ...mockSystemWideConfig, promotion: true });

            expect(spectator.query(EditorComponent)?.init?.promotion).toBe(false);
        });

        it('should keep the tinymceprops field variable above the system-wide config', () => {
            render({
                ...WYSIWYG_MOCK,
                fieldVariables: [
                    {
                        clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
                        fieldId: '1',
                        id: '1',
                        key: 'tinymceprops',
                        value: '{ "systemWideOption": "from-field", "toolbar1": "undo redo" }'
                    }
                ]
            });

            respond({ ...mockSystemWideConfig, toolbar1: 'bold italic' });

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining({
                    systemWideOption: 'from-field',
                    toolbar1: 'undo redo'
                })
            );
        });
    });

    /**
     * AC-209 — a third-party editor owns its DOM, so `<label for>` cannot reach inside it. Both
     * editors expose a documented option for the accessible name of their own surface, which is
     * where the field name belongs: otherwise the control announces itself generically, or with no
     * name at all.
     */
    it('should name the editor iframe from the field so it is not announced unnamed', () => {
        render();
        respond(mockSystemWideConfig);

        const config = spectator.component.$editorConfig();

        // Two surfaces: the body inside the iframe, announced once inside the editing area, and
        // the frame itself, announced on the way in. TinyMCE hardcodes the latter otherwise.
        expect(config.iframe_aria_text).toBe(WYSIWYG_MOCK.name);
        expect(config.iframe_attrs).toEqual({ title: WYSIWYG_MOCK.name });
    });

    it('should initialize editor with correct configuration', () => {
        render();
        respond(mockSystemWideConfig);

        dotWysiwygPluginService = spectator.inject(DotWysiwygPluginService, true);

        expect(spectator.component.$wideConfig()).toEqual(mockSystemWideConfig);

        const expectedConfiguration = {
            ...DEFAULT_TINYMCE_CONFIG,
            ...mockSystemWideConfig,
            iframe_aria_text: WYSIWYG_MOCK.name,
            iframe_attrs: { title: WYSIWYG_MOCK.name },
            promotion: false,
            setup: (editor: Editor) => dotWysiwygPluginService.initializePlugins(editor)
        };

        expect(JSON.stringify(spectator.component.$editorConfig())).toEqual(
            JSON.stringify(expectedConfiguration)
        );
    });

    it('should follow a later emission of the system wide props', () => {
        const newSystemWideConfig = { systemWideOption: 'new_value' };

        render();
        respond(mockSystemWideConfig);

        expect(JSON.stringify(spectator.component.$editorConfig())).toEqual(
            JSON.stringify({
                ...DEFAULT_TINYMCE_CONFIG,
                ...mockSystemWideConfig,
                // TinyMCE renders into an iframe; this is its own option for that iframe's name.
                iframe_aria_text: WYSIWYG_MOCK.name,
                iframe_attrs: { title: WYSIWYG_MOCK.name },
                promotion: false,
                setup: (editor: Editor) => dotWysiwygPluginService.initializePlugins(editor)
            })
        );

        respond(newSystemWideConfig);

        expect(JSON.stringify(spectator.component.$editorConfig())).toEqual(
            JSON.stringify({
                ...DEFAULT_TINYMCE_CONFIG,
                ...newSystemWideConfig,
                // TinyMCE renders into an iframe; this is its own option for that iframe's name.
                iframe_aria_text: WYSIWYG_MOCK.name,
                iframe_attrs: { title: WYSIWYG_MOCK.name },
                promotion: false,
                setup: (editor: Editor) => dotWysiwygPluginService.initializePlugins(editor)
            })
        );
    });

    it('should parse custom props from field variables', () => {
        const fieldVariables = [
            {
                clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
                fieldId: '1',
                id: '1',
                key: 'tinymceprops',
                value: '{ "toolbar1": "undo redo"}'
            }
        ];

        render({ ...WYSIWYG_MOCK, fieldVariables });
        respond(mockSystemWideConfig);

        expect(JSON.stringify(spectator.component.$editorConfig())).toEqual(
            JSON.stringify({
                ...DEFAULT_TINYMCE_CONFIG,
                ...mockSystemWideConfig,
                ...{ toolbar1: 'undo redo' },
                // TinyMCE renders into an iframe; this is its own option for that iframe's name.
                iframe_aria_text: WYSIWYG_MOCK.name,
                iframe_attrs: { title: WYSIWYG_MOCK.name },
                promotion: false,
                setup: (editor: Editor) => dotWysiwygPluginService.initializePlugins(editor)
            })
        );
    });

    /**
     * #38858 review — the editing area is TinyMCE's own iframe, so the author's events there never
     * reach the edit-content form, which only marks a field edited for an interaction inside it.
     * The component forwards them from its host, as an iframe custom field does.
     */
    describe('interactions inside the editor iframe', () => {
        let editorDoc: Document;
        let forwarded: FieldInteractionDetail[];

        const initEditor = (): void =>
            spectator.component.handleEditorInit({ editor: fakeEditor(editorDoc) });

        beforeEach(() => {
            editorDoc = document.implementation.createHTMLDocument('tinymce');
            forwarded = [];

            // jsdom can't make a trusted event, and the field forwards only those by default
            // (synthetic ones are covered in field-interaction.util.spec.ts). This filter
            // accepts the event, as a real one by the author would be.
            render(WYSIWYG_MOCK, [{ provide: FIELD_AUTHOR_EVENT_FILTER, useValue: () => true }]);
            respond(mockSystemWideConfig);

            spectator.element.addEventListener(FIELD_INTERACTION_EVENT, (event) => {
                if (event instanceof CustomEvent) {
                    forwarded.push(event.detail);
                }
            });
        });

        it('should forward typing in the editor as a bubbling field interaction', () => {
            const reachedParent = vi.fn();
            spectator.hostElement.addEventListener(FIELD_INTERACTION_EVENT, reachedParent);
            initEditor();

            editorDoc.body.dispatchEvent(new Event('input', { bubbles: true }));

            expect(forwarded).toEqual([{ type: 'input' }]);
            // Bubbles, so the form's listener above the field sees it.
            expect(reachedParent).toHaveBeenCalledTimes(1);
        });

        it('should pass the key of a keydown so the form can ignore navigation keys', () => {
            initEditor();

            editorDoc.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'a', bubbles: true }));
            editorDoc.body.dispatchEvent(
                new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true })
            );

            expect(forwarded).toEqual([
                { type: 'keydown', key: 'a' },
                { type: 'keydown', key: 'ArrowLeft' }
            ]);
        });

        it('should forward the event before TinyMCE hands the change to the form control', () => {
            const order: string[] = [];
            // TinyMCE's own listener on the body, which feeds `<editor>`'s value accessor.
            editorDoc.body.addEventListener('input', () => order.push('editor change'));
            spectator.element.addEventListener(FIELD_INTERACTION_EVENT, () =>
                order.push('interaction')
            );
            initEditor();

            editorDoc.body.dispatchEvent(new Event('input', { bubbles: true }));

            expect(order).toEqual(['interaction', 'editor change']);
        });

        it('should stop forwarding once the field is destroyed', () => {
            initEditor();

            spectator.fixture.destroy();
            editorDoc.body.dispatchEvent(new Event('input', { bubbles: true }));

            expect(forwarded).toEqual([]);
        });
    });

    describe('browse buttons in the image and link dialogs', () => {
        const filePickerCallback = vi.fn();

        /** Renders the field with `tinymceprops`, and the plugin service offering the picker. */
        const renderWithFilePicker = (tinymceprops?: string) => {
            const field = tinymceprops
                ? {
                      ...WYSIWYG_MOCK,
                      fieldVariables: [
                          {
                              clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable',
                              fieldId: '1',
                              id: '1',
                              key: 'tinymceprops',
                              value: tinymceprops
                          }
                      ]
                  }
                : WYSIWYG_MOCK;

            spectator = createHost(HOST_TEMPLATE, {
                hostProps: {
                    formGroup: new FormGroup({ [field.variable]: new FormControl() }),
                    field,
                    hasError: false
                }
            });

            // `$editorConfig` is computed on first read, so the stub only has to be in place
            // before change detection.
            vi.mocked(
                spectator.inject(DotWysiwygPluginService, true).filePickerOptions
            ).mockReturnValue({
                file_picker_types: 'file image',
                file_picker_callback: filePickerCallback
            });
            spectator.detectChanges();
            respond(mockSystemWideConfig);

            return spectator.component.$editorConfig();
        };

        it('should hand TinyMCE the picker callback from the plugin service', () => {
            const config = renderWithFilePicker();

            expect(config.file_picker_types).toBe('file image');
            expect(config.file_picker_callback).toBe(filePickerCallback);
        });

        it('should let the system-wide and field configs narrow which dialogs get a button', () => {
            // Image dialog only — a customer who does not want editors browsing for links.
            const config = renderWithFilePicker('{ "file_picker_types": "image" }');

            expect(config.file_picker_types).toBe('image');
            // A JSON config cannot carry a function, so the callback always survives the merge.
            expect(config.file_picker_callback).toBe(filePickerCallback);
        });
    });
});
