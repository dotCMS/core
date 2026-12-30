import { EditorComponent, TINYMCE_SCRIPT_SRC } from '@tinymce/tinymce-angular';
import { of } from 'rxjs';
import { Editor, RawEditorOptions } from 'tinymce';

import {
    ChangeDetectionStrategy,
    Component,
    computed,
    effect,
    ElementRef,
    inject,
    input,
    OnDestroy,
    OnInit,
    signal,
    untracked
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ControlContainer, ReactiveFormsModule } from '@angular/forms';

import { DialogService } from 'primeng/dynamicdialog';
import { SkeletonModule } from 'primeng/skeleton';

import { catchError, defaultIfEmpty, map } from 'rxjs/operators';

import { DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';
import { asNumber, asString } from '@dotcms/utils';

import { DotWysiwygTinymceService } from './service/dot-wysiwyg-tinymce.service';

import {
    FIELD_AUTHOR_EVENT_FILTER,
    forwardFieldInteractions
} from '../../../../utils/field-interaction.util';
import { getFieldVariablesParsed, stringToJson } from '../../../../utils/functions.util';
import { DotFieldLoadingOverlayComponent } from '../../../dot-card-field/components/dot-field-loading-overlay/dot-field-loading-overlay.component';
import { DotFieldLoadable, FIELD_LOAD_TIMEOUT_MS } from '../../../shared/field-loading.util';
import {
    DEFAULT_TINYMCE_CONFIG,
    TINYMCE_DEFAULT_HEIGHT
} from '../../dot-edit-content-wysiwyg-field.constant';
import { DotWysiwygPluginService } from '../../dot-wysiwyg-plugin/dot-wysiwyg-plugin.service';

/** The part of TinyMCE's editor this component uses. */
export type DotTinymceEditor = Pick<Editor, 'on' | 'getDoc' | 'execCommand' | 'remove'>;

// The preview constants and the stylesheet metrics copy TinyMCE 6.8.4's default config and
// oxide skin: re-check them when TinyMCE is upgraded.

/** Toolbar-button skeleton widths (px) per group, shaped like the default `toolbar1`. */
const PREVIEW_TOOLBAR_GROUPS: number[][] = [
    [34, 34],
    [34, 34],
    [34, 34, 34, 34],
    [44, 44, 34, 34, 34, 34]
];

/** Menubar skeleton widths (px): File, Edit, View, Insert, Format, Tools, Table, Help. */
const PREVIEW_MENUBAR_WIDTHS = [26, 26, 32, 38, 46, 36, 34, 30];

/**
 * How long (ms) the editor gets to initialise before the field stops loading anyway and starts a
 * default editor instead: if TinyMCE's script fails or `tinymce.init` throws on a bad `get.vtl`
 * option, `onInit` never fires.
 */
export const EDITOR_INIT_TIMEOUT_MS = FIELD_LOAD_TIMEOUT_MS;

/** Shown under the field when its custom configuration was not loaded or broke the editor. */
export const WYSIWYG_LOAD_ERROR = 'dot.edit.content.field.loading.wysiwyg.error';

/** The system-wide config request, once settled; `failed` when it errored (not a 404). */
interface WideConfigAnswer {
    config: RawEditorOptions | null;
    failed: boolean;
}

/** TinyMCE's default `min_height`, in px (silver theme). */
const TINYMCE_DEFAULT_MIN_HEIGHT = 100;

/**
 * The editor's CSS height for a config: pixel values are clamped to `min_height` / `max_height`
 * as TinyMCE's silver theme does; other CSS lengths are used as is.
 */
function editorHeight(config: RawEditorOptions): string {
    const { height, min_height, max_height } = config;
    const text = asString(height)?.trim();
    const pixels =
        asNumber(height) ??
        (text && /^\d+(\.\d+)?(px)?$/.test(text) ? parseFloat(text) : undefined);

    if (pixels === undefined) {
        return text || `${TINYMCE_DEFAULT_HEIGHT}px`;
    }

    const minHeight = asNumber(min_height) ?? TINYMCE_DEFAULT_MIN_HEIGHT;
    const maxHeight = asNumber(max_height) ?? Infinity;

    return `${Math.max(minHeight, Math.min(pixels, maxHeight))}px`;
}

/** How many toolbar rows a config renders, as TinyMCE counts them. */
function countToolbarRows(config: RawEditorOptions): number {
    const options = config as Record<string, unknown>;
    const numbered = Object.keys(options).filter(
        (key) => /^toolbar\d+$/.test(key) && !!options[key]
    ).length;

    if (numbered) {
        return numbered;
    }

    if (Array.isArray(config.toolbar)) {
        return config.toolbar.length;
    }

    return config.toolbar === false ? 0 : 1;
}

@Component({
    selector: 'dot-wysiwyg-tinymce',
    imports: [
        DotFieldLoadingOverlayComponent,
        DotMessagePipe,
        EditorComponent,
        ReactiveFormsModule,
        SkeletonModule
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
export class DotWysiwygTinymceComponent implements OnInit, OnDestroy, DotFieldLoadable {
    #dotWysiwygPluginService = inject(DotWysiwygPluginService);
    #dotWysiwygTinymceService = inject(DotWysiwygTinymceService);
    readonly #controlContainer = inject(ControlContainer);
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

    /** Initialised and two frames later, so TinyMCE's iframe has painted under the preview. */
    readonly #editorReady = signal(false);

    #swapFrameId: number | null = null;

    #initTimeoutId: ReturnType<typeof setTimeout> | null = null;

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
     * The `/api/vtl/tinymceprops` request (`get.vtl`): `undefined` while in flight. A failure
     * (anything but the 404 of an instance with no `get.vtl`) settles it with no config, so the
     * editor still opens; a request that completes without a value (cancelled) does too.
     */
    readonly #wideConfigAnswer = toSignal<WideConfigAnswer>(
        this.#dotWysiwygTinymceService.getProps().pipe(
            map((config): WideConfigAnswer => ({ config, failed: false })),
            catchError(() => of<WideConfigAnswer>({ config: null, failed: true })),
            defaultIfEmpty<WideConfigAnswer, WideConfigAnswer>({ config: null, failed: false })
        )
    );

    /**
     * System-wide TinyMCE configuration served by `/api/vtl/tinymceprops` (`get.vtl`).
     * `undefined` while the request is in flight; `null` when there is none or it failed.
     */
    $wideConfig = computed(() => {
        const answer = this.#wideConfigAnswer();

        return answer === undefined ? undefined : answer.config;
    });

    /**
     * Whether the editor did not initialise in time. The field then stops loading and replaces it
     * with one built from the default config, since the custom one is the likely cause.
     */
    readonly #$initTimedOut = signal(false);

    /**
     * The editor attempt the template renders: `<editor>` reads `init` once, so starting over
     * with the default config means a new `<editor>`, which a new attempt keys.
     */
    protected readonly $editorAttempt = computed(() => (this.#$initTimedOut() ? 1 : 0));

    /** Why the custom configuration is not in use, as a message key; `null` while it is. */
    readonly $loadError = computed(() =>
        this.#wideConfigAnswer()?.failed || this.#$initTimedOut() ? WYSIWYG_LOAD_ERROR : null
    );

    /**
     * Whether the system-wide configuration request has settled (answered or failed).
     *
     * `<editor>` reads `init` once, when it calls `tinymce.init()`, and never again, so it
     * must not exist before the system-wide config is known: creating it earlier silently
     * drops `get.vtl` whenever TinyMCE is already loaded (every in-app navigation and most
     * full reloads). A failed request still settles, so the editor always opens.
     */
    $configReady = computed(() => this.$wideConfig() !== undefined);

    /** Whether the editor is still loading; the field shows a read-only preview meanwhile. */
    readonly $isLoading = computed(() => !this.#editorReady());

    /** The preview's shape, matching the editor the config builds so the swap moves nothing. */
    protected readonly $preview = computed(() => {
        const config = this.$editorConfig();

        return {
            height: editorHeight(config),
            menubar: config.menubar !== false,
            toolbarRows: Array.from({ length: countToolbarRows(config) }, (_, row) => row),
            statusbar: config.statusbar !== false
        };
    });

    /** The stored value shown in the preview (sanitised by `[innerHTML]`), read in `ngOnInit`. */
    protected previewHtml = '';

    protected readonly previewToolbarGroups = PREVIEW_TOOLBAR_GROUPS;

    protected readonly previewMenubarWidths = PREVIEW_MENUBAR_WIDTHS;

    /**
     * A computed property that generates the configuration object for the TinyMCE editor.
     * This configuration merges default settings, wide configuration settings,
     * and custom properties specific to the content field. Additionally, it sets
     * up the editor with initial plugins using the `dotWysiwygPluginService`.
     */
    $editorConfig = computed<RawEditorOptions>(() => {
        // After a timed-out init, the custom configs are left out: they are the likely cause.
        const useCustomConfig = !this.#$initTimedOut();
        const config: RawEditorOptions = {
            ...DEFAULT_TINYMCE_CONFIG,
            // Browse buttons in the image and link dialogs. Before the configs below so they can
            // still narrow `file_picker_types`; the callback itself is a function, which no JSON
            // config can express or override.
            ...this.#dotWysiwygPluginService.filePickerOptions(),
            ...(useCustomConfig ? this.$wideConfig() || {} : {}),
            ...(useCustomConfig ? this.$customPropsContentField() : {}),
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
        if (this.#editor && !this.$isLoading()) {
            this.#editor.execCommand('mceInsertContent', false, content);
        }
    }

    /**
     * The TinyMCE editor, once initialised; `null` before that and after it is removed.
     */
    #editor: DotTinymceEditor | null = null;

    constructor() {
        // The init fallback starts when the config settles, which is when `<editor>` is created.
        effect(() => {
            if (this.$configReady()) {
                untracked(() => this.#startInitTimeout());
            }
        });
    }

    /** Reads the stored value the loading preview shows. */
    ngOnInit(): void {
        const value = this.#controlContainer.control?.get(this.$field().variable)?.value;
        this.previewHtml = asString(value) ?? '';
    }

    /**
     * Starts the fallback for an `onInit` that never fires: the field stops loading, says the
     * custom configuration is not in use, and starts a default editor in place of the stuck one.
     */
    #startInitTimeout(): void {
        if (this.#editorReady() || this.#initTimeoutId !== null) {
            return;
        }

        this.#initTimeoutId = setTimeout(() => {
            this.#initTimeoutId = null;
            this.#$initTimedOut.set(true);
            this.#editorReady.set(true);
        }, EDITOR_INIT_TIMEOUT_MS);
    }

    /** Cancels the pending init fallback and the pending swap frame, if any. */
    #clearPendingReady(): void {
        if (this.#initTimeoutId !== null) {
            clearTimeout(this.#initTimeoutId);
            this.#initTimeoutId = null;
        }

        if (this.#swapFrameId !== null) {
            cancelAnimationFrame(this.#swapFrameId);
            this.#swapFrameId = null;
        }
    }

    /**
     * Handles the initialization of the editor instance.
     *
     * The editing area is TinyMCE's own iframe, whose events never reach the edit-content form,
     * so they are forwarded from this field's element (see {@link forwardFieldInteractions});
     * otherwise typing in the editor would not count as an edit and could be discarded silently.
     *
     * The preview stays two animation frames longer, so TinyMCE's iframe paints under it first.
     *
     * @param event TinyMCE's init event, carrying the editor
     */
    handleEditorInit(event: { editor: DotTinymceEditor }): void {
        // A re-created editor must not leave the previous init's frame running.
        this.#clearPendingReady();

        this.#editor = event.editor;
        this.#editor.on('focus', () => this.$isFocused.set(true));
        this.#editor.on('blur', () => this.$isFocused.set(false));

        this.#stopForwardingInteractions?.();
        this.#stopForwardingInteractions = forwardFieldInteractions(
            this.#editor.getDoc(),
            this.#host.nativeElement,
            this.#isAuthorEvent
        );

        this.#swapFrameId = requestAnimationFrame(() => {
            this.#swapFrameId = requestAnimationFrame(() => {
                this.#swapFrameId = null;
                this.#editorReady.set(true);
            });
        });
    }

    /**
     * Stops forwarding the editor's interactions and removes the editor.
     */
    ngOnDestroy(): void {
        this.#clearPendingReady();

        this.#stopForwardingInteractions?.();
        this.#stopForwardingInteractions = null;

        if (this.#editor) {
            this.#editor.remove();
            this.#editor = null;
        }
    }
}
