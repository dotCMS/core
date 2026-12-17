import { signalMethod } from '@ngrx/signals';

import {
    ChangeDetectionStrategy,
    Component,
    computed,
    ElementRef,
    inject,
    input,
    NgZone,
    OnDestroy,
    OnInit,
    SecurityContext,
    signal,
    viewChild
} from '@angular/core';
import { ControlContainer, FormGroupDirective, ReactiveFormsModule } from '@angular/forms';
import { DomSanitizer } from '@angular/platform-browser';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { DialogService } from 'primeng/dynamicdialog';
import { InputTextModule } from 'primeng/inputtext';

import { DotSiteService } from '@dotcms/data-access';
import { ContentTypeCustomField, DotCMSContentlet } from '@dotcms/dotcms-models';
import { createFormBridge, FormBridge } from '@dotcms/edit-content-bridge';
import { WINDOW } from '@dotcms/utils';

import { DotEditContentStore } from '../../../../store/edit-content.store';
import { CUSTOM_FIELD_LOAD_ERROR, DotFieldLoadable } from '../../../shared/field-loading.util';

/**
 * Renders custom fields using the native web components approach.
 * Supports both inline and modal display modes based on field configuration.
 * Provides a FormBridge API for bidirectional communication with custom field.
 */
@Component({
    selector: 'dot-native-field',
    template: '<div #container></div>',
    changeDetection: ChangeDetectionStrategy.OnPush,
    viewProviders: [
        {
            provide: ControlContainer,
            useFactory: () => inject(ControlContainer, { skipSelf: true })
        }
    ],
    providers: [
        {
            provide: WINDOW,
            useValue: window
        },
        DialogService
    ],
    imports: [ButtonModule, InputTextModule, DialogModule, ReactiveFormsModule]
})
export class NativeFieldComponent implements OnInit, OnDestroy, DotFieldLoadable {
    /**
     * The DOM sanitizer to validate the template code structure.
     * Note: We use sanitize() for validation only, not for blocking scripts/styles,
     * as those are required functionality for custom fields.
     */
    #domSanitizer = inject(DomSanitizer);
    /**
     * The edit-content store, used to propagate field visibility changes
     * from the BridgeAPI (show/hide) into Angular state.
     */
    readonly #store = inject(DotEditContentStore);
    /**
     * The field to render.
     */
    $field = input.required<ContentTypeCustomField>({ alias: 'field' });
    /**
     * The content type to render the field for.
     */
    $contentlet = input.required<DotCMSContentlet>({ alias: 'contentlet' });
    /**
     * A readonly field that holds an instance of the DialogService.
     * This service is injected using Angular's dependency injection mechanism.
     * It is used to manage dialog interactions within the component.
     */
    readonly #dialogService = inject(DialogService);

    /** Resolves the site `openBrowserModal` browses; see `createFormBridge`. */
    readonly #siteService = inject(DotSiteService);
    /**
     * The template code of the field.
     * This content is expected to be sanitized on the backend before reaching this component.
     */
    $templateCode = computed(() => {
        const rendered = this.$field().rendered;
        return rendered;
    });
    /**
     * The form bridge to communicate with the custom field.
     */
    #formBridge: FormBridge | null = null;
    /**
     * The zone to run the code in.
     */
    #zone = inject(NgZone);
    /**
     * The window object.
     */
    #window = inject(WINDOW);
    /**
     * The control container to get the form.
     */
    #controlContainer = inject(ControlContainer);
    /**
     * The container element to render the custom field in.
     */
    $container = viewChild.required<ElementRef>('container');
    /**
     * Whether the custom field is mounted.
     */
    $isBridgeReady = signal(false);
    /** Whether the template and its scripts are still being mounted. */
    readonly #$isLoading = signal(true);
    readonly $isLoading = this.#$isLoading.asReadonly();
    /** Whether the template was rejected or one of its scripts failed to load. */
    readonly #$loadFailed = signal(false);
    /** Set when the field did not mount completely; it stays usable as far as it got. */
    readonly $loadError = computed(() => (this.#$loadFailed() ? CUSTOM_FIELD_LOAD_ERROR : null));
    /**
     * References to style elements created by this component.
     */
    #styleElements: HTMLStyleElement[] = [];
    /**
     * Set on destroy, so scripts still waiting on an external one are never inserted.
     */
    #isDestroyed = false;

    constructor() {
        this.mountComponent(this.$isBridgeReady);
    }

    ngOnInit() {
        this.initializeFormBridge();
    }

    private initializeFormBridge(): void {
        const form = (this.#controlContainer as FormGroupDirective).form;

        this.#formBridge = createFormBridge({
            type: 'angular',
            form,
            zone: this.#zone,
            dialogService: this.#dialogService,
            // The bridge has no injector of its own, so the site lookup is handed to it.
            resolveSite: () => this.#siteService.getCurrentSite(),
            onFieldVisibilityChange: (fieldVariable, visible) => {
                this.#store.setFieldVisibility(fieldVariable, visible);
            }
        });

        this.#window['DotCustomFieldApi'] = this.#formBridge;
        this.$isBridgeReady.set(true);
    }

    /**
     * Validates that the template code has valid structure.
     * This performs basic validation - full sanitization must occur on the backend.
     *
     * SECURITY NOTE: This method does NOT sanitize content as scripts and styles are required.
     * All security validation and sanitization must be performed on the backend before
     * the content reaches this component.
     *
     * @param templateCode - The HTML template code to validate
     * @returns true if the template code passes basic validation
     */
    private validateTemplateCode(templateCode: string): boolean {
        if (!templateCode || typeof templateCode !== 'string') {
            return false;
        }

        // Basic validation: ensure it's not empty after trimming
        if (templateCode.trim().length === 0) {
            return false;
        }

        // Validate HTML structure using DOMParser to catch malformed HTML
        // Note: This only validates structure, not content security
        try {
            const parser = new DOMParser();
            const doc = parser.parseFromString(templateCode, 'text/html');
            const parserErrors = doc.querySelectorAll('parsererror');

            if (parserErrors.length > 0) {
                console.warn(
                    '[NativeFieldComponent] Malformed HTML detected in template code. ' +
                        'Content may not render correctly.'
                );
                // Still proceed - some parsing errors might be false positives
            }

            // Use DomSanitizer to check what would be sanitized (for informational purposes only)
            // This helps identify potential security concerns, but we don't block execution
            // Note: DomSanitizer will remove scripts/styles, which is expected behavior
            // but we need them for custom field functionality, so we proceed regardless
            try {
                this.#domSanitizer.sanitize(SecurityContext.HTML, templateCode);
                // Sanitization check completed - scripts/styles would be removed by sanitizer
                // but we proceed as they are required for custom field functionality
            } catch (error) {
                console.error('[NativeFieldComponent] Sanitization error:', error);
                return false;
            }

            return true;
        } catch (error) {
            console.error('[NativeFieldComponent] Template code validation error:', error);
            return false;
        }
    }

    readonly mountComponent = signalMethod<boolean>((isBridgeReady) => {
        if (!isBridgeReady) {
            return;
        }

        const templateCode = this.$templateCode();

        // Blank is no template, not a broken one: nothing to mount and nothing to report.
        if (!templateCode?.trim()) {
            this.#$isLoading.set(false);
            return;
        }

        // Validate template code structure
        // SECURITY: This performs basic validation. Full sanitization must occur on the backend.
        if (!this.validateTemplateCode(templateCode)) {
            console.error('[NativeFieldComponent] Invalid template code structure');
            this.#$loadFailed.set(true);
            this.#$isLoading.set(false);
            return;
        }

        const hostElement = this.$container().nativeElement;

        // If the container is already mounted, do nothing
        if (hostElement.innerHTML.length > 0) {
            this.#$isLoading.set(false);
            return;
        }

        // 1. Clean up previous style elements
        this.#styleElements.forEach((styleElement) => {
            if (styleElement.parentNode) {
                styleElement.parentNode.removeChild(styleElement);
            }
        });
        this.#styleElements = [];

        // 2. Clear the content of the container
        hostElement.innerHTML = '';

        // 3. Parse the template code as HTML
        // SECURITY NOTE: This parses and executes arbitrary HTML/JS/CSS.
        // The content is assumed to be sanitized on the backend before reaching this component.
        const parser = new DOMParser();
        const doc = parser.parseFromString(templateCode, 'text/html');

        // Check for parsing errors (DOMParser may add error elements for malformed XML)
        const parserErrors = doc.querySelectorAll('parsererror');
        if (parserErrors.length > 0) {
            console.warn(
                '[NativeFieldComponent] HTML parsing warnings detected. Content may be malformed.'
            );
        }

        // 4. Get the scripts and styles
        const scripts = Array.from(doc.querySelectorAll('script'));
        const styles = Array.from(doc.querySelectorAll('style'));

        // 5. Remove the parsed scripts and styles from the virtual tree to avoid duplication
        // (The scripts parsed by DOMParser do not execute, but occupy space in the DOM if inserted as is)
        scripts.forEach((script) => script.remove());
        styles.forEach((style) => style.remove());

        // 6. Append the nodes to the host element
        const nodes = Array.from(doc.body.childNodes);
        nodes.forEach((node) => hostElement.appendChild(node));

        // 7. Insert styles into the document head
        // SECURITY: Styles are inserted as-is. Content must be sanitized on the backend.
        styles.forEach((parsedStyle) => {
            const styleElement = this.#window.document.createElement('style');

            // Copy attributes (type, media, etc.)
            // SECURITY: All attributes are copied. Backend should validate allowed attributes.
            Array.from(parsedStyle.attributes).forEach((attr) => {
                styleElement.setAttribute(attr.name, attr.value);
            });

            // Copy inline content
            if (parsedStyle.textContent) {
                styleElement.textContent = parsedStyle.textContent;
            }

            // Insert into document head
            this.#window.document.head.appendChild(styleElement);
            // Keep reference for cleanup
            this.#styleElements.push(styleElement);
        });

        // 8. Recreate and inject all scripts to execute them
        // SECURITY: Scripts are executed as-is. Content must be sanitized on the backend.
        // Consider implementing Content Security Policy (CSP) at the application level
        // to restrict script sources and execution contexts.
        this.#insertScripts(scripts, hostElement).finally(() => this.#$isLoading.set(false));
    });

    /**
     * Inserts the template's scripts in the order they appear, as the browser would on a page.
     *
     * A script added from code with `src` loads asynchronously, so an inline script after it would
     * otherwise run before the library it depends on (a map, a picker) is there. Each external
     * script is awaited — on `load` or `error`, so a broken URL cannot stall the rest — unless the
     * template marked it `async` itself or it is a module, which already opt out of ordering.
     *
     * @param scripts - The scripts parsed out of the template, in document order
     * @param hostElement - The element the scripts are appended to
     */
    async #insertScripts(scripts: HTMLScriptElement[], hostElement: HTMLElement): Promise<void> {
        for (const parsedScript of scripts) {
            if (this.#isDestroyed) {
                return;
            }

            const scriptElement = this.#window.document.createElement('script');

            // A. Copy attributes (src, type, async, defer, integrity, etc.)
            // This is crucial for external libraries like Google Maps or Analytics
            // SECURITY: All attributes are copied. Backend should validate:
            // - 'src' URLs are from trusted domains
            // - 'integrity' hashes match expected values
            // - 'type' is allowed (e.g., 'text/javascript', 'module')
            Array.from(parsedScript.attributes).forEach((attr) => {
                scriptElement.setAttribute(attr.name, attr.value);
            });

            // B. Copy inline content if exists
            // SECURITY: Inline scripts are executed. Backend must sanitize script content.
            if (parsedScript.textContent) {
                scriptElement.textContent = parsedScript.textContent;
            }

            const mustWait =
                scriptElement.hasAttribute('src') &&
                !scriptElement.hasAttribute('async') &&
                scriptElement.type !== 'module';
            const settled = mustWait
                ? new Promise<void>((resolve) => {
                      scriptElement.addEventListener('load', () => resolve(), { once: true });
                      scriptElement.addEventListener(
                          'error',
                          () => {
                              this.#$loadFailed.set(true);
                              resolve();
                          },
                          { once: true }
                      );
                  })
                : null;

            // C. Inject to execute
            hostElement.appendChild(scriptElement);

            if (settled) {
                await settled;
            }
        }
    }

    ngOnDestroy(): void {
        this.#isDestroyed = true;

        // Clean up style elements
        this.#styleElements.forEach((styleElement) => {
            if (styleElement.parentNode) {
                styleElement.parentNode.removeChild(styleElement);
            }
        });
        this.#styleElements = [];

        // Clean up hostElement completely
        const hostElement = this.$container()?.nativeElement;
        if (hostElement) {
            // Remove all child nodes
            while (hostElement.firstChild) {
                hostElement.removeChild(hostElement.firstChild);
            }
            // Clear innerHTML to ensure everything is removed
            hostElement.innerHTML = '';
        }

        if (this.#formBridge) {
            this.#formBridge.destroy();
        }
    }
}
