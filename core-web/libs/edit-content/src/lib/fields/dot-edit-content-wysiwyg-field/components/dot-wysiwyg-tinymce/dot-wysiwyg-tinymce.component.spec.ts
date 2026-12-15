import { byTestId, createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { EditorComponent } from '@tinymce/tinymce-angular';
import { of, Subject } from 'rxjs';
import { Editor, RawEditorOptions } from 'tinymce';
import { vi } from 'vitest';

import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, Provider } from '@angular/core';
import { fakeAsync, tick } from '@angular/core/testing';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { delay } from 'rxjs/operators';

import { DotUploadFileService } from '@dotcms/data-access';
import { DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { createFakeWYSIWYGField } from '@dotcms/utils-testing';

import {
    DotTinymceEditor,
    DotWysiwygTinymceComponent,
    EDITOR_INIT_TIMEOUT_MS,
    WYSIWYG_LOAD_ERROR
} from './dot-wysiwyg-tinymce.component';
import { DotWysiwygTinymceService } from './service/dot-wysiwyg-tinymce.service';

import {
    FIELD_INTERACTION_EVENT,
    FieldInteractionDetail
} from '../../../../models/dot-edit-content-form.interface';
import { FIELD_AUTHOR_EVENT_FILTER } from '../../../../utils/field-interaction.util';
import {
    MockAnimationFrames,
    mockAnimationFrames
} from '../../../shared/testing/field-loading.testing';
import {
    DEFAULT_TINYMCE_CONFIG,
    TINYMCE_DEFAULT_HEIGHT
} from '../../dot-edit-content-wysiwyg-field.constant';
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

    /**
     * `requestAnimationFrame` callbacks, run by hand: the preview goes two frames after the
     * editor's `onInit`, once TinyMCE's iframe has painted under it.
     */
    let frames: MockAnimationFrames;

    /** Runs the next `count` animation frames, then change detection. */
    const runFrames = (count: number) => {
        frames.run(count);
        spectator.detectChanges();
    };

    /** The editor initialises and paints: `onInit`, then two frames. */
    const editorReady = (editor: DotTinymceEditor = fakeEditor()) => {
        spectator.component.handleEditorInit({ editor });
        runFrames(2);
    };

    beforeEach(() => {
        frames = mockAnimationFrames();
    });

    afterEach(() => frames.restore());

    describe('system-wide config (/api/vtl/tinymceprops)', () => {
        it('should create the editor only once the config has settled, and only once (#38884)', fakeAsync(() => {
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

            expect(spectator.queryAll(EditorComponent)).toHaveLength(0);

            tick(50);
            spectator.detectChanges();

            const editor = spectator.query(EditorComponent);

            expect(spectator.queryAll(EditorComponent)).toHaveLength(1);
            // TinyMCE reads `init` once, so get.vtl must be in the config it is created with.
            expect(editor?.init).toEqual(expect.objectContaining(mockSystemWideConfig));

            editorReady();

            expect(spectator.queryAll(EditorComponent)).toHaveLength(1);
            expect(spectator.query(EditorComponent)).toBe(editor);
        }));

        it('should create the editor with the system-wide options once they arrive', () => {
            render();
            respond(mockSystemWideConfig);

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining({ ...DEFAULT_TINYMCE_CONFIG, ...mockSystemWideConfig })
            );
        });

        it('should open the editor with the basic config and no error when there is no get.vtl', () => {
            render();

            // The service maps the 404 of an instance without get.vtl to `null`.
            respond(null);

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining(DEFAULT_TINYMCE_CONFIG)
            );
            expect(spectator.component.$loadError()).toBeNull();
        });

        it('should still open the editor, with the basic config, when the request fails (#38884 AC7)', () => {
            render();

            props$.error(new HttpErrorResponse({ status: 500 }));
            spectator.detectChanges();

            expect(spectator.component.$loadError()).toBe(WYSIWYG_LOAD_ERROR);

            const init = spectator.query(EditorComponent)?.init;

            expect(spectator.queryAll(EditorComponent)).toHaveLength(1);
            expect(init).toEqual(expect.objectContaining(DEFAULT_TINYMCE_CONFIG));
            expect(init).not.toHaveProperty('systemWideOption');

            editorReady();

            expect(spectator.component.$isLoading()).toBe(false);
        });

        it('should create the editor with the defaults when the request completes without answering (#38724 review)', () => {
            render();

            // A cancelled request completes with no value; the field must not wait forever.
            props$.complete();
            spectator.detectChanges();
            editorReady();

            expect(spectator.query(EditorComponent)?.init).toEqual(
                expect.objectContaining(DEFAULT_TINYMCE_CONFIG)
            );
            expect(spectator.component.$isLoading()).toBe(false);
        });
    });

    // #38884: until the editor is ready, a read-only preview shaped like it shows the stored
    // value under the overlay, and the editor (once created) is inert under the preview.
    describe('loading state', () => {
        const STORED = '<p>Stored <strong>content</strong></p>';

        const preview = () => spectator.query(byTestId('wysiwyg-preview'));
        const previewContent = () => spectator.query(byTestId('wysiwyg-preview-content'));
        const overlays = () => spectator.queryAll(byTestId('field-loading-overlay'));
        const editorFrame = () => spectator.query(byTestId('wysiwyg-editor-frame'));
        const container = () => spectator.query<HTMLElement>(byTestId('wysiwyg-container'));
        const editors = () => spectator.queryAll(byTestId('wysiwyg-editor'));

        const renderStored = (value: string | null = STORED) => {
            spectator = createHost(HOST_TEMPLATE, {
                hostProps: {
                    formGroup: new FormGroup({
                        [WYSIWYG_MOCK.variable]: new FormControl(value)
                    }),
                    field: WYSIWYG_MOCK,
                    hasError: false
                }
            });
            spectator.detectChanges();
        };

        it('should show the stored value read-only, with a toolbar skeleton and one overlay, while the config is pending', () => {
            renderStored();

            expect(editors()).toHaveLength(0);
            expect(previewContent()?.innerHTML).toBe(STORED);
            expect(preview()?.hasAttribute('inert')).toBe(true);
            expect(preview()?.getAttribute('aria-hidden')).toBe('true');
            expect(spectator.queryAll(byTestId('wysiwyg-preview-toolbar'))).toHaveLength(1);
            expect(preview()?.querySelectorAll('p-skeleton').length).toBeGreaterThan(10);
            expect(overlays()).toHaveLength(1);
            // The overlay's status message must stay reachable: never inside the inert preview.
            expect(overlays()[0].closest('[inert]')).toBeNull();
        });

        it('should keep the box at the height the editor is created with', () => {
            renderStored();

            // No config sets a height: TinyMCE's own default, now explicit in the default config.
            expect(container()?.style.height).toBe(`${TINYMCE_DEFAULT_HEIGHT}px`);
            expect(container()?.style.height).toBe('400px');

            respond(mockSystemWideConfig);

            expect(spectator.query(EditorComponent)?.init?.height).toBe(TINYMCE_DEFAULT_HEIGHT);
            expect(container()?.style.height).toBe(
                `${spectator.query(EditorComponent)?.init?.height}px`
            );
        });

        it.each([
            ['a number', { height: 480 }, '480px'],
            ['a pixel string', { height: '520px' }, '520px'],
            ['another CSS length', { height: '30em' }, '30em'],
            ['a height under min_height', { height: 50 }, '100px'],
            ['a height over max_height', { height: 900, max_height: 600 }, '600px'],
            ['a min_height above the height', { height: 300, min_height: 350 }, '350px']
        ])(
            'should follow the get.vtl height when it sets %s, as TinyMCE sizes it',
            (_case, config, expected) => {
                renderStored();
                respond(config);

                expect(spectator.query(EditorComponent)?.init).toEqual(
                    expect.objectContaining(config)
                );
                expect(container()?.style.height).toBe(expected);
            }
        );

        it('should shape the preview like the editor the config will build', () => {
            renderStored();

            expect(spectator.query(byTestId('wysiwyg-preview-menubar'))).toBeNull();

            respond({ menubar: true, toolbar2: 'code' });

            expect(spectator.query(byTestId('wysiwyg-preview-menubar'))).toBeTruthy();
            expect(spectator.queryAll(byTestId('wysiwyg-preview-toolbar'))).toHaveLength(2);
        });

        it('should leave the preview empty for an empty value', () => {
            renderStored(null);

            expect(previewContent()?.innerHTML).toBe('');
        });

        it("should keep Angular's sanitizer on the preview", () => {
            renderStored('<p>Safe</p><img src="x" onerror="alert(1)">');

            expect(previewContent()?.querySelector('p')?.textContent).toBe('Safe');
            expect(previewContent()?.innerHTML).not.toContain('onerror');
        });

        it('should mount the one editor visible but inert under the preview once the config settles', () => {
            renderStored();
            respond(mockSystemWideConfig);

            expect(editors()).toHaveLength(1);
            expect(editorFrame()?.hasAttribute('inert')).toBe(true);
            expect(editorFrame()?.classList).not.toContain('invisible');
            expect(editorFrame()?.classList).not.toContain('hidden');
            expect(preview()).toBeTruthy();
            expect(overlays()).toHaveLength(1);
        });

        it('should keep the preview and the overlay until the editor has initialised and painted', () => {
            renderStored();
            respond(mockSystemWideConfig);

            spectator.component.handleEditorInit({ editor: fakeEditor() });
            spectator.detectChanges();

            expect(preview()).toBeTruthy();
            expect(overlays()).toHaveLength(1);

            runFrames(1);

            expect(preview()).toBeTruthy();
            expect(overlays()).toHaveLength(1);

            runFrames(1);

            expect(preview()).toBeNull();
            expect(overlays()).toHaveLength(0);
            expect(editorFrame()?.hasAttribute('inert')).toBe(false);
            expect(container()?.style.height).toBe('');
            expect(editors()).toHaveLength(1);
        });

        it("should mark the container loading, which hides TinyMCE's own throbber, until ready", () => {
            renderStored();

            expect(container()?.classList).toContain('dot-wysiwyg-tinymce__container--loading');

            respond(null);
            editorReady();

            expect(container()?.classList).not.toContain('dot-wysiwyg-tinymce__container--loading');
        });

        it('should hand the stored value to the editor and keep the control pristine throughout', () => {
            renderStored();
            const control = spectator.hostComponent.formGroup.get(WYSIWYG_MOCK.variable);

            respond(mockSystemWideConfig);

            expect(spectator.query(EditorComponent)?.initialValue).toBe(STORED);

            editorReady();

            expect(control?.value).toBe(STORED);
            expect(control?.dirty).toBe(false);
        });

        it('should not insert content while the editor is loading', () => {
            const editor = fakeEditor();
            renderStored();
            respond(mockSystemWideConfig);
            spectator.component.handleEditorInit({ editor });

            spectator.component.insertContent('$text.get("key")');

            expect(editor.execCommand).not.toHaveBeenCalled();

            runFrames(2);
            spectator.component.insertContent('$text.get("key")');

            expect(editor.execCommand).toHaveBeenCalledTimes(1);
        });

        it('should stop loading and start a default editor when it never initialises (#38884 AC7)', () => {
            vi.useFakeTimers();
            try {
                renderStored();
                respond({ ...mockSystemWideConfig, toolbar1: 'broken' });
                const stuckEditor = spectator.query(EditorComponent);

                vi.advanceTimersByTime(EDITOR_INIT_TIMEOUT_MS - 1);
                spectator.detectChanges();

                expect(preview()).toBeTruthy();
                expect(overlays()).toHaveLength(1);
                expect(spectator.component.$loadError()).toBeNull();

                vi.advanceTimersByTime(1);
                spectator.detectChanges();

                const fallbackEditor = spectator.query(EditorComponent);

                expect(preview()).toBeNull();
                expect(overlays()).toHaveLength(0);
                expect(editorFrame()?.hasAttribute('inert')).toBe(false);
                expect(spectator.component.$loadError()).toBe(WYSIWYG_LOAD_ERROR);
                // A new editor, built without the custom config that likely broke the first one.
                expect(editors()).toHaveLength(1);
                expect(fallbackEditor).not.toBe(stuckEditor);
                expect(fallbackEditor?.init).toEqual(
                    expect.objectContaining(DEFAULT_TINYMCE_CONFIG)
                );
                expect(fallbackEditor?.init).not.toHaveProperty('toolbar1', 'broken');
            } finally {
                vi.useRealTimers();
            }
        });

        it('should not fall back once the editor has initialised', () => {
            vi.useFakeTimers();
            try {
                renderStored();
                respond(mockSystemWideConfig);
                editorReady();
                const editor = spectator.query(EditorComponent);

                vi.advanceTimersByTime(EDITOR_INIT_TIMEOUT_MS);
                spectator.detectChanges();

                expect(spectator.component.$loadError()).toBeNull();
                expect(spectator.query(EditorComponent)).toBe(editor);
            } finally {
                vi.useRealTimers();
            }
        });

        it("should cancel the first init's pending swap when the editor initialises again", () => {
            renderStored();
            respond(mockSystemWideConfig);
            spectator.component.handleEditorInit({ editor: fakeEditor() });
            runFrames(1);
            const pendingFrameId = vi.mocked(window.requestAnimationFrame).mock.results.at(-1)
                ?.value as number;
            vi.mocked(window.cancelAnimationFrame).mockClear();

            spectator.component.handleEditorInit({ editor: fakeEditor() });

            expect(window.cancelAnimationFrame).toHaveBeenCalledExactlyOnceWith(pendingFrameId);
        });

        it('should cancel the pending swap when the field is destroyed', () => {
            renderStored();
            respond(mockSystemWideConfig);
            spectator.component.handleEditorInit({ editor: fakeEditor() });

            spectator.fixture.destroy();

            expect(window.cancelAnimationFrame).toHaveBeenCalled();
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
