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
        it('should create the editor right away with the basic config, then re-create it with the system-wide one (#38884)', fakeAsync(() => {
            // The request answers 50ms after the editor was created.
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

            const basicEditor = spectator.query(EditorComponent);

            expect(basicEditor?.init).toEqual(expect.objectContaining(DEFAULT_TINYMCE_CONFIG));
            expect(basicEditor?.init).not.toHaveProperty('systemWideOption');

            tick(50);
            spectator.detectChanges();

            // TinyMCE reads `init` once, so get.vtl only applies to a new editor.
            const finalEditor = spectator.query(EditorComponent);

            expect(finalEditor).not.toBe(basicEditor);
            expect(finalEditor?.init).toEqual(expect.objectContaining(mockSystemWideConfig));
        }));

        it('should create the editor with the system-wide options once they arrive', () => {
            render();

            expect(spectator.query(EditorComponent)?.init).not.toHaveProperty('systemWideOption');

            respond(mockSystemWideConfig);

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining({ ...DEFAULT_TINYMCE_CONFIG, ...mockSystemWideConfig })
            );
        });

        it('should keep the basic editor, without re-creating it, when the request fails', () => {
            render();
            const basicEditor = spectator.query(EditorComponent);

            // The service maps a 404 (no get.vtl), 403 or 5xx to `null`.
            respond(null);

            const init = spectator.query(EditorComponent)?.init;

            expect(spectator.query(EditorComponent)).toBe(basicEditor);
            expect(init).toEqual(expect.objectContaining(DEFAULT_TINYMCE_CONFIG));
            expect(init).not.toHaveProperty('systemWideOption');
        });

        it('should create the editor with the defaults when the request completes without answering (#38724 review)', () => {
            render();

            // A cancelled request completes with no value; the field must not wait forever.
            props$.complete();
            spectator.detectChanges();
            spectator.component.handleEditorInit({ editor: fakeEditor() });
            spectator.detectChanges();

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining(DEFAULT_TINYMCE_CONFIG)
            );
            expect(spectator.component.$isLoading()).toBe(false);
        });
    });

    // #38884: the stored content shows right away, inert under the glass, until the editor with
    // the final config has initialised.
    describe('loading state', () => {
        const overlay = () => spectator.query(byTestId('field-loading-overlay'));
        const editorElement = () => spectator.query('editor');
        const container = () => spectator.query('.dot-wysiwyg-tinymce__container');

        it('should cover the inert editor with the glass while the config is pending', () => {
            render();

            expect(overlay()).toBeTruthy();
            expect(editorElement()?.hasAttribute('inert')).toBe(true);
            expect(container()?.getAttribute('aria-busy')).toBe('true');
        });

        it('should keep the glass when only the basic editor has initialised', () => {
            render();
            spectator.component.handleEditorInit({ editor: fakeEditor() }, 0);
            spectator.detectChanges();

            expect(overlay()).toBeTruthy();
        });

        it('should keep the glass until the re-created editor has initialised', () => {
            render();
            spectator.component.handleEditorInit({ editor: fakeEditor() }, 0);
            respond(mockSystemWideConfig);

            expect(overlay()).toBeTruthy();
            expect(editorElement()?.hasAttribute('inert')).toBe(true);

            spectator.component.handleEditorInit({ editor: fakeEditor() }, 1);
            spectator.detectChanges();

            expect(overlay()).toBeNull();
            expect(editorElement()?.hasAttribute('inert')).toBe(false);
            expect(container()?.getAttribute('aria-busy')).toBeNull();
        });

        it('should keep exactly one overlay from the first render until the final editor is ready', () => {
            const overlays = () => spectator.queryAll(byTestId('field-loading-overlay')).length;

            render();
            expect(overlays()).toBe(1);

            spectator.component.handleEditorInit({ editor: fakeEditor() }, 0);
            spectator.detectChanges();
            expect(overlays()).toBe(1);

            respond(mockSystemWideConfig);
            expect(overlays()).toBe(1);

            spectator.component.handleEditorInit({ editor: fakeEditor() }, 1);
            spectator.detectChanges();
            expect(overlays()).toBe(0);
        });

        it('should keep the basic editor in place, with the new one building hidden behind it, until the new one is ready', () => {
            render();
            const basicEditor = spectator.query(EditorComponent);
            spectator.component.handleEditorInit({ editor: fakeEditor() }, 0);
            respond(mockSystemWideConfig);

            const [shown, pending] = spectator.queryAll('editor');
            const editors = spectator.queryAll(EditorComponent);

            expect(editors).toHaveLength(2);
            expect(editors[0]).toBe(basicEditor);
            expect(shown.getAttribute('data-testid')).toBe('wysiwyg-editor');
            expect(shown.classList).not.toContain('invisible');
            expect(pending.getAttribute('data-testid')).toBe('wysiwyg-pending-editor');
            expect(pending.classList).toContain('invisible');
            expect(pending.classList).toContain('absolute');
            expect(pending.hasAttribute('inert')).toBe(true);
            expect(editors[1].init).toEqual(expect.objectContaining(mockSystemWideConfig));

            spectator.component.handleEditorInit({ editor: fakeEditor() }, 1);
            spectator.detectChanges();

            const [finalElement] = spectator.queryAll('editor');

            expect(spectator.queryAll(EditorComponent)).toHaveLength(1);
            expect(spectator.query(EditorComponent)).toBe(editors[1]);
            expect(finalElement.getAttribute('data-testid')).toBe('wysiwyg-editor');
            expect(finalElement.classList).not.toContain('invisible');
        });

        it('should ignore a late init from the editor being replaced', () => {
            render();
            spectator.component.handleEditorInit({ editor: fakeEditor() }, 0);
            respond(mockSystemWideConfig);

            spectator.component.handleEditorInit({ editor: fakeEditor() }, 0);
            spectator.detectChanges();

            expect(spectator.component.$isLoading()).toBe(true);
            expect(spectator.queryAll(EditorComponent)).toHaveLength(2);
        });

        it('should not keep a basic editor that never initialised', () => {
            render();
            respond(mockSystemWideConfig);

            expect(spectator.queryAll(EditorComponent)).toHaveLength(1);
            expect(spectator.query('editor')?.classList).not.toContain('invisible');
        });

        it('should mark the container loading, which hides TinyMCE\'s own throbber, until ready', () => {
            render();

            expect(container()?.classList).toContain('dot-wysiwyg-tinymce__container--loading');

            respond(null);
            spectator.component.handleEditorInit({ editor: fakeEditor() });
            spectator.detectChanges();

            expect(container()?.classList).not.toContain('dot-wysiwyg-tinymce__container--loading');
        });

        it('should drop the glass once the basic editor is ready when the request fails', () => {
            render();
            respond(null);
            spectator.component.handleEditorInit({ editor: fakeEditor() });
            spectator.detectChanges();

            expect(overlay()).toBeNull();
            expect(editorElement()?.hasAttribute('inert')).toBe(false);
        });

        it('should hand the stored value to the re-created editor without dirtying the control', () => {
            spectator = createHost(HOST_TEMPLATE, {
                hostProps: {
                    formGroup: new FormGroup({
                        [WYSIWYG_MOCK.variable]: new FormControl('<p>Stored</p>')
                    }),
                    field: WYSIWYG_MOCK,
                    hasError: false
                }
            });
            spectator.detectChanges();

            expect(spectator.query(EditorComponent)?.initialValue).toBe('<p>Stored</p>');

            respond(mockSystemWideConfig);

            const control = spectator.hostComponent.formGroup.get(WYSIWYG_MOCK.variable);

            expect(spectator.query(EditorComponent)?.initialValue).toBe('<p>Stored</p>');
            expect(control?.value).toBe('<p>Stored</p>');
            expect(control?.dirty).toBe(false);
        });

        it('should not insert content while the editor is loading', () => {
            const editor = fakeEditor();
            render();
            spectator.component.handleEditorInit({ editor }, 0);
            respond(mockSystemWideConfig);

            spectator.component.insertContent('$text.get("key")');

            expect(editor.execCommand).not.toHaveBeenCalled();
        });
    });

    describe('system-wide config, precedence', () => {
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
