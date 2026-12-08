import {
    ChangeDetectionStrategy,
    Component,
    computed,
    effect,
    ElementRef,
    HostListener,
    inject,
    input,
    NgZone,
    OnDestroy,
    signal,
    untracked,
    viewChild
} from '@angular/core';
import { ControlContainer, FormGroupDirective, ReactiveFormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { DialogService } from 'primeng/dynamicdialog';
import { InputTextModule } from 'primeng/inputtext';

import { DotSiteService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { createFormBridge, FormBridge } from '@dotcms/edit-content-bridge';
import { SafeUrlPipe } from '@dotcms/ui';
import { WINDOW } from '@dotcms/utils';

import { CustomFieldConfig } from '../../../../models/dot-edit-content-custom-field.interface';
import { DEFAULT_CUSTOM_FIELD_CONFIG } from '../../../../models/dot-edit-content-field.constant';
import {
    FIELD_AUTHOR_EVENT_FILTER,
    forwardFieldInteractions
} from '../../../../utils/field-interaction.util';
import { createCustomFieldConfig } from '../../../../utils/functions.util';
import { INPUT_TEXT_OPTIONS } from '../../../dot-edit-content-text-field/utils';
import {
    CUSTOM_FIELD_LOAD_ERROR,
    DotFieldLoadable,
    FIELD_LOAD_TIMEOUT_MS
} from '../../../shared/field-loading.util';

/**
 * Renders custom fields using the legacy iframe-based approach (VTL templates).
 * Supports both inline and modal display modes based on field configuration.
 * Provides a FormBridge API for bidirectional communication with iframe content.
 */
@Component({
    selector: 'dot-iframe-field',
    imports: [SafeUrlPipe, ButtonModule, InputTextModule, DialogModule, ReactiveFormsModule],
    templateUrl: './iframe-field.component.html',
    styleUrls: ['./iframe-field.component.scss'],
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
    host: {
        // A Custom Field renders its Velocity inside an iframe, and ARIA cannot cross a document
        // boundary — nothing in there can be named from out here. The region is named instead.
        role: 'group',
        '[attr.aria-labelledby]': "$field() ? 'label-' + $field().variable : null",
        '[class.no-label]': '!$showLabel()'
    }
})
export class IframeFieldComponent implements OnDestroy, DotFieldLoadable {
    /**
     * The field to render.
     */
    $field = input<DotCMSContentTypeField>(null, { alias: 'field' });
    /**
     * The content type to render the field for.
     */
    $contentType = input<string>(null, { alias: 'contentType' });
    /**
     * The iframe element to render the custom field in.
     */
    $iframe = viewChild<ElementRef<HTMLIFrameElement>>('iframe');
    /**
     * The contentlet to render the field for.
     */
    $contentlet = input<DotCMSContentlet>(null, { alias: 'contentlet' });
    /**
     * Whether to show the label.
     */
    $showLabel = input<boolean>(true, { alias: 'showLabel' });
    /**
     * The inode of the content to render the field for.
     */
    $inode = computed(() => this.$contentlet()?.inode);
    /**
     * The window object.
     */
    #window = inject(WINDOW);
    /**
     * The allowed origins to receive messages from.
     */
    private readonly ALLOWED_ORIGINS = [this.#window.location.origin];

    /**
     * Whether the iframe is in fullscreen mode.
     */
    $isFullscreen = signal(false);
    /**
     * The variables to pass to the custom field.
     */
    $variables = signal<Record<string, string>>({});

    /**
     * The source URL for the custom field.
     */
    $src = computed(() => {
        const field = this.$field();
        const contentType = this.$contentType();
        const inode = this.$inode() || '';
        const fieldConfig = this.$fieldConfig();

        if (!field || !contentType) {
            return '';
        }

        const params = new URLSearchParams({
            variable: contentType,
            field: field.variable,
            inode
        });

        // Add modal parameter if in modal mode
        if (fieldConfig.showAsModal) {
            params.set('modal', 'true');
        }

        const url = `/html/legacy_custom_field/legacy-custom-field.jsp?${params}`;

        return url;
    });

    /**
     * The title for the iframe.
     */
    $iframeTitle = computed(() => {
        const field = this.$field();

        return field ? `Content Type ${field.variable} and field ${field.name}` : '';
    });

    /**
     * The minimum height for the container based on whether the label is shown or not.
     */
    $minContainerHeight = computed(() => {
        return this.$showLabel() ? '40px' : '17px';
    });

    /**
     * Computed field configuration that combines default values with field variables.
     */
    $fieldConfig = computed((): CustomFieldConfig => {
        const field = this.$field();

        if (!field?.fieldVariables) {
            // Return default config if no field variables
            return DEFAULT_CUSTOM_FIELD_CONFIG;
        }

        return createCustomFieldConfig(field.fieldVariables);
    });

    /**
     * The form bridge to communicate with the custom field.
     */
    #formBridge: FormBridge;
    /**
     * The control container to get the form.
     */
    #controlContainer = inject(ControlContainer);
    /**
     * The zone to run the code in.
     */
    #zone = inject(NgZone);
    /**
     * A private field that holds an instance of the DialogService.
     * This service is injected using Angular's dependency injection mechanism.
     * It is used to manage dialog interactions within the component.
     */
    readonly #dialogService = inject(DialogService);

    /** Resolves the site `openBrowserModal` browses; see `createFormBridge`. */
    readonly #siteService = inject(DotSiteService);
    /** The field's own element, where interactions inside the iframe are forwarded. */
    readonly #host = inject<ElementRef<HTMLElement>>(ElementRef);
    /** Which events inside the field are the author's; script-dispatched ones are not. */
    readonly #isAuthorEvent = inject(FIELD_AUTHOR_EVENT_FILTER);

    /** Removes the interaction listeners from the iframe document; `null` while none. */
    #stopForwardingInteractions: (() => void) | null = null;

    /**
     * Whether the modal dialog is visible
     */
    $showModal = signal(false);

    /**
     * The input text options for the custom field.
     */
    protected readonly inputTextOptions = INPUT_TEXT_OPTIONS;

    /**
     * Handles messages from the custom field and toggles fullscreen mode.
     * @param event - The message event.
     */
    @HostListener('window:message', ['$event'])
    onMessageFromCustomField({ data, origin }: MessageEvent) {
        if (!this.ALLOWED_ORIGINS.includes(origin)) {
            console.warn('❌ Message received from unauthorized origin:', origin);

            return;
        }

        // Ignore messages that don't have the expected structure
        if (!data || typeof data !== 'object' || !('type' in data)) {
            return;
        }

        switch (data.type) {
            case 'toggleFullscreen':
                this.$isFullscreen.update((value) => !value);
                break;

            case 'dotcms:iframe:resize':
                this.handleIframeResize(data.height, data.fieldVariable);
                break;

            default:
                console.warn('❓ Unknown message type:', data.type);
        }
    }

    /**
     * Handles iframe resize requests from the custom field.
     * @param height - The new height for the iframe.
     * @param fieldVariable - The field variable to identify which iframe sent the message.
     * @param iframeId - The unique iframe identifier.
     */
    private handleIframeResize(height: number, fieldVariable?: string): void {
        // Skip auto-resize for modal mode - use fixed dimensions from config
        const fieldConfig = this.$fieldConfig();
        if (fieldConfig.showAsModal) {
            return;
        }

        // Check if this message is for this specific iframe
        const currentFieldVariable = this.$field()?.variable;
        if (fieldVariable && currentFieldVariable !== fieldVariable) {
            return;
        }

        const iframeEl = this.$iframe()?.nativeElement;
        if (!iframeEl) {
            return;
        }

        if (!height || height <= 0) {
            return;
        }

        // Update iframe height smoothly
        iframeEl.style.height = `${height}px`;
        iframeEl.dataset.lastHeight = height.toString();

        // Ensure iframe allows dropdowns to be visible
        iframeEl.style.overflow = 'visible';
        iframeEl.style.zIndex = '1000';
    }

    readonly #$iframeLoaded = signal(false);

    /** Whether the inline iframe did not fire `load` within {@link FIELD_LOAD_TIMEOUT_MS}. */
    readonly #$loadTimedOut = signal(false);

    #loadTimeoutId: ReturnType<typeof setTimeout> | null = null;

    /** Whether the inline iframe is expected to load; the modal mode loads only when opened. */
    readonly #$awaitsInlineLoad = computed(
        () => !!this.$src() && !this.$fieldConfig().showAsModal && !this.#$iframeLoaded()
    );

    /**
     * Whether the inline iframe hasn't loaded yet. A page that never fires `load` (hung or
     * blocked) stops counting after {@link FIELD_LOAD_TIMEOUT_MS}, so the field never stays
     * disabled.
     */
    readonly $isLoading = computed(() => this.#$awaitsInlineLoad() && !this.#$loadTimedOut());

    /** Set while the page has timed out without loading; a late `load` clears it. */
    readonly $loadError = computed(() =>
        this.#$loadTimedOut() && !this.#$iframeLoaded() ? CUSTOM_FIELD_LOAD_ERROR : null
    );

    constructor() {
        effect(() => {
            if (this.#$awaitsInlineLoad()) {
                untracked(() => this.#startLoadTimeout());
            }
        });
    }

    /**
     * Starts the timer that ends loading if the inline iframe never fires `load`. It runs outside
     * Angular's zone, so a pending timer does not hold the app unstable for ten seconds.
     */
    #startLoadTimeout(): void {
        if (this.#loadTimeoutId !== null || this.#$loadTimedOut()) {
            return;
        }

        this.#zone.runOutsideAngular(() => {
            this.#loadTimeoutId = setTimeout(() => {
                this.#loadTimeoutId = null;
                this.#zone.run(() => this.#$loadTimedOut.set(true));
            }, FIELD_LOAD_TIMEOUT_MS);
        });
    }

    /** Cancels the pending load timeout, if any. */
    #clearLoadTimeout(): void {
        if (this.#loadTimeoutId !== null) {
            clearTimeout(this.#loadTimeoutId);
            this.#loadTimeoutId = null;
        }
    }

    /**
     * Handles the iframe load event.
     */
    onIframeLoad() {
        this.#clearLoadTimeout();
        this.#$iframeLoaded.set(true);
        const iframeEl = this.$iframe()?.nativeElement;
        if (!iframeEl) return;

        iframeEl.classList.add('loaded');
        this.#listenForInteractions(iframeEl);
        this.initializeFormBridge();
        this.$variables.set(this.initializeVariables());

        const iframeWindow = this.getIframeWindow();
        if (!iframeWindow) return;

        this.#zone.run(() => {
            this.initializeCustomFieldApi(iframeWindow);
        });
    }

    /**
     * Forwards the events a person makes inside the iframe's document to the field's element (see
     * {@link forwardFieldInteractions}): the edit-content form only sees events in its own
     * document, so without this a real edit inside an iframe custom field never counts as one.
     * Called on every load: the listeners on the previous document are removed first, so each
     * event is forwarded once. The iframe is same origin (the bridge already reaches its window);
     * if its document can't be read, nothing is listened to.
     *
     * @param iframeEl The custom field's iframe
     */
    #listenForInteractions(iframeEl: HTMLIFrameElement): void {
        this.#stopListeningForInteractions();

        let doc: Document | null = null;
        try {
            doc = iframeEl.contentDocument;
        } catch {
            doc = null;
        }

        if (!doc) {
            return;
        }

        this.#stopForwardingInteractions = forwardFieldInteractions(
            doc,
            this.#host.nativeElement,
            this.#isAuthorEvent
        );
    }

    /** Removes the interaction listeners from the iframe document, if any. */
    #stopListeningForInteractions(): void {
        this.#stopForwardingInteractions?.();
        this.#stopForwardingInteractions = null;
    }

    /**
     * Initializes the variables for the custom field.
     * @returns The variables for the custom field.
     */
    private initializeVariables(): Record<string, string> {
        return this.$field().fieldVariables.reduce(
            (acc, { key, value }) => {
                acc[key] = value;

                return acc;
            },
            {} as Record<string, string>
        );
    }

    /**
     * Initializes the form bridge.
     */
    private initializeFormBridge(): void {
        const form = (this.#controlContainer as FormGroupDirective).form;

        this.#formBridge = createFormBridge({
            type: 'angular',
            form,
            zone: this.#zone,
            dialogService: this.#dialogService,
            // The bridge has no injector of its own, so the site lookup is handed to it.
            resolveSite: () => this.#siteService.getCurrentSite()
        });
    }

    /**
     * Gets the iframe window.
     */
    private getIframeWindow(): Window | null {
        const iframeEl = this.$iframe()?.nativeElement;
        if (!iframeEl) {
            console.warn('Iframe not initialized');

            return null;
        }

        const iframeWindow = iframeEl.contentWindow;
        if (!iframeWindow) {
            console.warn('Iframe window not available');

            return null;
        }

        return iframeWindow;
    }

    /**
     * Initializes the custom field API.
     * @param iframeWindow - The iframe window.
     */
    private initializeCustomFieldApi(iframeWindow: Window): void {
        try {
            if (!this.#formBridge) throw new Error('Form bridge not initialized');

            // Assign API only to iframe
            iframeWindow['DotCustomFieldApi'] = this.#formBridge;

            // Notify that the API is ready
            iframeWindow.postMessage({ type: 'dotcms:form:loaded' }, this.#window.location.origin);
        } catch (error) {
            console.error('Error initializing DotCustomFieldApi:', error);
        }
    }

    /**
     * Opens the custom field in a modal dialog
     */
    openModal(): void {
        this.$showModal.set(true);
    }

    /**
     * Closes the modal dialog
     */
    closeModal(): void {
        this.$showModal.set(false);
    }

    /**
     * Removes the iframe interaction listeners and destroys the form bridge.
     */
    ngOnDestroy(): void {
        this.#clearLoadTimeout();
        this.#stopListeningForInteractions();

        if (this.#formBridge) {
            this.#formBridge.destroy();
        }
    }
}
