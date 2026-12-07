import { EditorComponent, TINYMCE_SCRIPT_SRC } from '@tinymce/tinymce-angular';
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
import { DotFieldLoadable } from '../../../shared/field-loading.util';
import {
    DEFAULT_TINYMCE_CONFIG,
    TINYMCE_DEFAULT_HEIGHT
} from '../../dot-edit-content-wysiwyg-field.constant';
import { DotWysiwygPluginService } from '../../dot-wysiwyg-plugin/dot-wysiwyg-plugin.service';

/** The part of TinyMCE's editor this component uses. */
export type DotTinymceEditor = Pick<Editor, 'on' | 'getDoc' | 'execCommand' | 'remove'>;

/*
 * The preview constants below, like the metrics in the component's stylesheet, copy TinyMCE
 * 6.8.3's default config and oxide skin: re-check them when TinyMCE is upgraded.
 */

/**
 * Widths, in px, of the toolbar-button skeletons of the loading preview, by group. Shaped like
 * the default `toolbar1`: undo redo | bold italic | four alignments | lists, indents, image, hr.
 * TinyMCE moves what does not fit into a "more" button, so the real toolbar is one row too.
 */
const PREVIEW_TOOLBAR_GROUPS: number[][] = [
    [34, 34],
    [34, 34],
    [34, 34, 34, 34],
    [44, 44, 34, 34, 34, 34]
];

/**
 * Widths, in px, of the menu-item skeletons of the loading preview's menubar: File, Edit, View,
 * Insert, Format, Tools, Table, Help.
 */
const PREVIEW_MENUBAR_WIDTHS = [26, 26, 32, 38, 46, 36, 34, 30];

/**
 * How long, in ms, the editor gets to initialise once it is created before the field stops
 * loading anyway (#38884). TinyMCE's script can fail to load (the loader only listens for `load`)
 * or `tinymce.init` can throw on a bad `get.vtl` option; either way `onInit` never fires, and the
 * field must not stay inert under the overlay for good.
 */
export const EDITOR_INIT_TIMEOUT_MS = 10_000;

/** TinyMCE's default `min_height`, in px (silver theme). */
const TINYMCE_DEFAULT_MIN_HEIGHT = 100;

/**
 * The height TinyMCE gives the whole editor for a config, as CSS. A number, or a string of
 * pixels, is clamped to `min_height` / `max_height` as TinyMCE's silver theme does (`getHeight`);
 * any other CSS length (`50%`, `30em`) is used as is, as TinyMCE does.
 *
 * @param config The config the editor is created with
 * @returns The editor's height as CSS
 */
function editorHeight(config: RawEditorOptions): string {
    const { height, min_height, max_height } = config;
    const pixels =
        typeof height === 'number'
            ? height
            : typeof height === 'string' && /^\s*\d+(\.\d+)?(px)?\s*$/.test(height)
              ? parseFloat(height)
              : null;

    if (pixels === null) {
        return typeof height === 'string' && height.trim() ? height : `${TINYMCE_DEFAULT_HEIGHT}px`;
    }

    const minHeight = typeof min_height === 'number' ? min_height : TINYMCE_DEFAULT_MIN_HEIGHT;
    const capped = Math.max(
        minHeight,
        typeof max_height === 'number' ? Math.min(pixels, max_height) : pixels
    );

    return `${capped}px`;
}

/**
 * How many toolbar rows a config renders: one per non-empty `toolbarN` option, else one per entry
 * of a `toolbar` array, else none when `toolbar` is `false`, else one.
 *
 * @param config The editor config
 * @returns The number of toolbar rows
 */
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
    /** The form the field's control lives in, to read the stored value for the preview. */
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

    /**
     * Whether the editor is ready: it has initialised (`onInit`) and two animation frames have
     * passed, so TinyMCE's iframe has painted under the preview before the preview goes.
     */
    readonly #editorReady = signal(false);

    /** The pending `requestAnimationFrame` of the swap, cancelled if the field is destroyed. */
    #swapFrameId: number | null = null;

    /** The pending fallback that ends loading if the editor never initialises. */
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
     * System-wide TinyMCE configuration served by `/api/vtl/tinymceprops` (`get.vtl`).
     * `undefined` while the request is in flight; `null` when it failed (no `get.vtl`,
     * no scripting permission, server error), which the service maps for us, and also when
     * the request completes without a value (cancelled), so the editor never waits forever.
     */
    $wideConfig = toSignal<RawEditorOptions | null>(
        this.#dotWysiwygTinymceService.getProps().pipe(defaultIfEmpty(null))
    );

    /**
     * Whether the system-wide configuration request has settled (answered or failed). The
     * template creates `<editor>` only then.
     *
     * `<editor>` reads `init` once, when it calls `tinymce.init()`, and never again, so it must
     * not exist before the system-wide config is known: creating it earlier silently drops
     * `get.vtl` whenever TinyMCE is already loaded (every in-app navigation and most full
     * reloads). A failed request still settles, so the editor always opens.
     */
    $configReady = computed(() => this.$wideConfig() !== undefined);

    /**
     * Whether the editor is still loading (#38884): the system-wide config hasn't settled, or the
     * editor created once it did hasn't finished initialising and painting. Meanwhile the field
     * shows a read-only preview of the stored value under the loading overlay, and the editor
     * underneath is inert. Ends without the editor if it hasn't initialised
     * {@link EDITOR_INIT_TIMEOUT_MS} after it was created, so the field is never stuck loading.
     */
    readonly $isLoading = computed(() => !this.#editorReady());

    /**
     * The shape of the read-only preview shown while the editor loads: the same total height,
     * menubar and toolbar rows as the editor the current config will build, so the switch to the
     * real editor moves nothing. Follows the config: the default one until the system-wide config
     * settles, then the final one.
     */
    protected readonly $preview = computed(() => {
        const config = this.$editorConfig();

        return {
            height: editorHeight(config),
            menubar: config.menubar !== false,
            toolbarRows: Array.from({ length: countToolbarRows(config) }, (_, row) => row),
            statusbar: config.statusbar !== false
        };
    });

    /**
     * The stored value, rendered read-only in the preview. Angular's sanitizer cleans it, as for
     * any `[innerHTML]` binding. Read once, in `ngOnInit` (the field input isn't set before), since
     * nothing can change it while the editor loads.
     */
    protected previewHtml = '';

    /** Toolbar-button skeleton groups of the preview: widths of the buttons in each group. */
    protected readonly previewToolbarGroups = PREVIEW_TOOLBAR_GROUPS;

    /** Menu-item skeleton widths of the preview's menubar, when the config shows one. */
    protected readonly previewMenubarWidths = PREVIEW_MENUBAR_WIDTHS;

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
        // While loading, the editor is inert and still hidden under the preview.
        if (this.#editor && !this.$isLoading()) {
            this.#editor.execCommand('mceInsertContent', false, content);
        }
    }

    /**
     * The TinyMCE editor, once initialised; `null` before that and after it is removed.
     */
    #editor: DotTinymceEditor | null = null;

    constructor() {
        // The editor exists from the moment the config settles: from then on it has
        // EDITOR_INIT_TIMEOUT_MS to initialise before the field stops loading without it.
        effect(() => {
            if (this.$configReady()) {
                untracked(() => this.#startInitTimeout());
            }
        });
    }

    /**
     * Reads the stored value the loading preview shows.
     */
    ngOnInit(): void {
        const value = this.#controlContainer.control?.get(this.$field().variable)?.value;
        this.previewHtml = typeof value === 'string' ? value : '';
    }

    /**
     * Starts the fallback that ends loading if `onInit` never fires, unless the editor is already
     * ready or a fallback is already pending.
     */
    #startInitTimeout(): void {
        if (this.#editorReady() || this.#initTimeoutId !== null) {
            return;
        }

        this.#initTimeoutId = setTimeout(() => {
            this.#initTimeoutId = null;
            console.warn(
                `[DotWysiwygTinymceComponent] TinyMCE did not initialise within ${EDITOR_INIT_TIMEOUT_MS} ms; the field stops loading without it.`
            );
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
     * The preview and the overlay stay two animation frames longer, so TinyMCE's iframe has
     * painted underneath them before they go (#38884).
     *
     * @param event TinyMCE's init event, carrying the editor
     */
    handleEditorInit(event: { editor: DotTinymceEditor }): void {
        // A second init (TinyMCE re-created) must not leave the first one's frame running.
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
     * Cancels the pending ready work, stops forwarding the editor's interactions and removes the
     * editor.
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
