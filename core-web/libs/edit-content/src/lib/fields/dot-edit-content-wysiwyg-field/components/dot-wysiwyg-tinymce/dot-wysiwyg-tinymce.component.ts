import { EditorComponent, TINYMCE_SCRIPT_SRC } from '@tinymce/tinymce-angular';
import { Editor, RawEditorOptions } from 'tinymce';

import {
    ChangeDetectionStrategy,
    Component,
    computed,
    ElementRef,
    inject,
    input,
    OnDestroy,
    signal
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ControlContainer, ReactiveFormsModule } from '@angular/forms';

import { DialogService } from 'primeng/dynamicdialog';

import { defaultIfEmpty } from 'rxjs/operators';

import { DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { DotWysiwygTinymceService } from './service/dot-wysiwyg-tinymce.service';

import {
    FIELD_AUTHOR_EVENT_FILTER,
    forwardFieldInteractions
} from '../../../../utils/field-interaction.util';
import { getFieldVariablesParsed, stringToJson } from '../../../../utils/functions.util';
import { DotFieldLoadingOverlayComponent } from '../../../dot-card-field/components/dot-field-loading-overlay/dot-field-loading-overlay.component';
import { DEFAULT_TINYMCE_CONFIG } from '../../dot-edit-content-wysiwyg-field.constant';
import { DotWysiwygPluginService } from '../../dot-wysiwyg-plugin/dot-wysiwyg-plugin.service';

/** The part of TinyMCE's editor this component uses. */
export type DotTinymceEditor = Pick<Editor, 'on' | 'getDoc' | 'execCommand' | 'remove'>;

@Component({
    selector: 'dot-wysiwyg-tinymce',
    imports: [
        DotFieldLoadingOverlayComponent,
        DotMessagePipe,
        EditorComponent,
        ReactiveFormsModule
    ],
    templateUrl: './dot-wysiwyg-tinymce.component.html',
    styleUrl: './dot-wysiwyg-tinymce.component.scss',
    viewProviders: [
        {
            provide: ControlContainer,
            useFactory: () => inject(ControlContainer, { skipSelf: true })
        }
    ],
    providers: [
        DialogService,
        DotWysiwygTinymceService,
        DotWysiwygPluginService,
        { provide: TINYMCE_SCRIPT_SRC, useValue: 'tinymce/tinymce.min.js' }
    ],
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotWysiwygTinymceComponent implements OnDestroy {
    #dotWysiwygPluginService = inject(DotWysiwygPluginService);
    #dotWysiwygTinymceService = inject(DotWysiwygTinymceService);
    /** The field's own element, where interactions inside the editor iframe are forwarded. */
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);
    /** Which events inside the field are the author's; script-dispatched ones are not. */
    readonly #isAuthorEvent = inject(FIELD_AUTHOR_EVENT_FILTER);
    /** Removes the interaction listeners from the editor's document; `null` while none. */
    #stopForwardingInteractions: (() => void) | null = null;

    /**
     * Represents a required DotCMS content type field.
     */
    $field = input.required<DotCMSContentTypeField>({ alias: 'field' });
    /**
     * Whether the field has an error.
     */
    $hasError = input.required<boolean>({ alias: 'hasError' });

    /**
     * Whether the TinyMCE editor iframe currently has focus.
     * Tracked via TinyMCE's focus/blur events because `:focus-within`
     * does not propagate from iframes in Chrome.
     */
    $isFocused = signal(false);

    /**
     * Version of the editor that last finished initialising (`onInit`), `null` before the first
     * one has. See {@link $editorVersion}.
     */
    readonly $initializedVersion = signal<number | null>(null);

    /**
     * A computed property that retrieves and parses custom TinyMCE properties that comes from
     * Field Variable with the name `tinymceprops`
     *
     */
    $customPropsContentField = computed(() => {
        const { fieldVariables } = this.$field();
        const { tinymceprops } = getFieldVariablesParsed(fieldVariables);

        return stringToJson(tinymceprops as string);
    });

    /**
     * System-wide TinyMCE configuration served by `/api/vtl/tinymceprops` (`get.vtl`).
     * `undefined` while the request is in flight; `null` when it failed (no `get.vtl`,
     * no scripting permission, server error), which the service maps for us, and also when
     * the request completes without a value (cancelled), so the editor never waits forever.
     */
    $wideConfig = toSignal<RawEditorOptions | null>(
        this.#dotWysiwygTinymceService.getProps().pipe(defaultIfEmpty(null))
    );

    /**
     * Whether the system-wide configuration request has settled (answered or failed).
     */
    $configReady = computed(() => this.$wideConfig() !== undefined);

    /**
     * Which editor to render: `0` for the one built with the basic config, `1` for the one built
     * once `/api/vtl/tinymceprops` answered with a config of its own (#38884).
     *
     * The editor is created right away with the basic config and the stored value, so the author
     * sees the content (under the loading overlay) instead of an empty box. But `<editor>` reads
     * `init` once, when it calls `tinymce.init()`, and never again: an editor created before the
     * system-wide config is known silently drops `get.vtl`. So when that config arrives the
     * template renders the editor under a new version, which destroys the basic one and creates a
     * new one with the final config, and the form control writes the stored value into it.
     *
     * A failed or empty answer (`null`, `{}`) changes nothing in the config, so the basic editor
     * stays and no re-init happens.
     */
    readonly $editorVersion = computed(() => {
        const wideConfig = this.$wideConfig();

        return wideConfig && Object.keys(wideConfig).length > 0 ? 1 : 0;
    });

    /**
     * Whether the editor is still loading (#38884): the system-wide config hasn't settled, or the
     * editor for the current {@link $editorVersion} hasn't finished initialising. The editor is
     * inert and covered by the loading overlay meanwhile, so nothing typed can be lost to the
     * re-init.
     */
    readonly $isLoading = computed(
        () => !this.$configReady() || this.$initializedVersion() !== this.$editorVersion()
    );

    /**
     * The editors to render, keyed by `version` in the template so a new version creates a new
     * editor with its `init`.
     *
     * Usually one. During a re-init there are two: the editor that already initialised stays
     * where it is, showing the stored value under the overlay, while the new one builds hidden
     * behind it (`pending`). Once the new one initialises the old one goes, in the same change
     * that drops the overlay, so the box never collapses or empties and the overlay never has a
     * gap (#38884). An editor that never initialised is not kept: there is nothing in it to show.
     */
    protected readonly $editors = computed(() => {
        const version = this.$editorVersion();
        const initializedVersion = this.$initializedVersion();
        const current = { version, init: this.$editorConfig(), pending: false };

        if (initializedVersion === null || initializedVersion === version) {
            return [current];
        }

        return [
            { version: initializedVersion, init: this.$editorConfig(), pending: false },
            { ...current, pending: true }
        ];
    });

    /**
     * A computed property that generates the configuration object for the TinyMCE editor.
     * This configuration merges default settings, wide configuration settings,
     * and custom properties specific to the content field. Additionally, it sets
     * up the editor with initial plugins using the `dotWysiwygPluginService`.
     */
    $editorConfig = computed<RawEditorOptions>(() => {
        const config: RawEditorOptions = {
            ...DEFAULT_TINYMCE_CONFIG,
            // Browse buttons in the image and link dialogs. Before the configs below so they can
            // still narrow `file_picker_types`; the callback itself is a function, which no JSON
            // config can express or override.
            ...this.#dotWysiwygPluginService.filePickerOptions(),
            ...(this.$wideConfig() || {}),
            ...this.$customPropsContentField(),
            // TinyMCE renders into an iframe, which no label outside can name. Two surfaces need
            // the field's name: `iframe_aria_text` labels the body inside the iframe, which is what
            // a screen reader announces once inside the editing area, and `iframe_attrs.title`
            // names the frame itself, which it announces on the way in. TinyMCE hardcodes that
            // title to "Rich Text Area" otherwise — identical for every rich-text field on the
            // form. Set after the spreads so a system-wide or per-field config cannot leave the
            // editor unnamed.
            iframe_aria_text: this.$field()?.name,
            iframe_attrs: { title: this.$field()?.name },
            // TinyMCE 6 shows an "Upgrade" promotion in the toolbar by default. Not in
            // dotCMS: forced off after the spreads so no system-wide or field config can
            // turn it back on.
            promotion: false,
            setup: (editor) => {
                this.#dotWysiwygPluginService.initializePlugins(editor);
            }
        };

        return config;
    });

    /**
     * Inserts content into the TinyMCE editor.
     *
     * @param {string} content - The content to insert into the editor.
     */
    insertContent(content: string): void {
        // While loading, the editor may be the basic one about to be replaced.
        if (this.#editor && !this.$isLoading()) {
            this.#editor.execCommand('mceInsertContent', false, content);
        }
    }

    /**
     * The TinyMCE editor, once initialised; `null` before that and after it is removed.
     */
    #editor: DotTinymceEditor | null = null;

    /**
     * Handles the initialization of the editor instance.
     *
     * The editing area is TinyMCE's own iframe, whose events never reach the edit-content form,
     * so they are forwarded from this field's element (see {@link forwardFieldInteractions});
     * otherwise typing in the editor would not count as an edit and could be discarded silently.
     *
     * @param event TinyMCE's init event, carrying the editor
     * @param version The {@link $editorVersion} the editor was created for; the current one when
     * omitted
     */
    handleEditorInit(
        event: { editor: DotTinymceEditor },
        version: number = this.$editorVersion()
    ): void {
        // An editor that is being replaced and initialises late is not the one to keep.
        if (version !== this.$editorVersion()) {
            return;
        }

        this.#editor = event.editor;
        this.$initializedVersion.set(version);
        this.#editor.on('focus', () => this.$isFocused.set(true));
        this.#editor.on('blur', () => this.$isFocused.set(false));

        this.#stopForwardingInteractions?.();
        this.#stopForwardingInteractions = forwardFieldInteractions(
            this.#editor.getDoc(),
            this.#host.nativeElement,
            this.#isAuthorEvent
        );
    }

    /**
     * Stops forwarding the editor's interactions and removes the editor.
     */
    ngOnDestroy(): void {
        this.#stopForwardingInteractions?.();
        this.#stopForwardingInteractions = null;

        if (this.#editor) {
            this.#editor.remove();
            this.#editor = null;
        }
    }
}
