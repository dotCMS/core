import { byTestId, createHostFactory, SpectatorHost } from '@openng/spectator/vitest';
import { Mock, vi } from 'vitest';

import { Provider } from '@angular/core';
import { DeferBlockState } from '@angular/core/testing';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';

import { DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { WINDOW } from '@dotcms/utils';
import { createFakeContentlet, createFakeCustomField } from '@dotcms/utils-testing';

import { IframeFieldComponent } from './iframe-field.component';

import {
    FIELD_INTERACTION_EVENT,
    FieldInteractionDetail
} from '../../../../models/dot-edit-content-form.interface';
import { FIELD_AUTHOR_EVENT_FILTER } from '../../../../utils/field-interaction.util';
import {
    CUSTOM_FIELD_LOAD_ERROR,
    FIELD_LOAD_TIMEOUT_MS
} from '../../../shared/field-loading.util';

const MOCK_CONTENT_TYPE_NAME = 'test';
const MOCK_INODE = 'test-inode';

const CUSTOM_FIELD_OPTIONS = {
    key: 'customFieldOptions',
    value: '{"showAsModal": true,"width": "398px", "height": "650px"}',
    id: 'customFieldOptions',
    fieldId: '123',
    clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
};

const CUSTOM_FIELD_OPTIONS_NO_MODAL = {
    key: 'customFieldOptions',
    value: '{"width": "398px", "height": "650px"}',
    id: 'customFieldOptions',
    fieldId: '123',
    clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
};

describe('IframeFieldComponent', () => {
    let spectator: SpectatorHost<IframeFieldComponent>;

    const CUSTOM_FIELD_WITH_VARIABLES = createFakeCustomField({
        fieldVariables: [CUSTOM_FIELD_OPTIONS]
    });

    const CUSTOM_FIELD_WITHOUT_MODAL = createFakeCustomField({
        fieldVariables: [CUSTOM_FIELD_OPTIONS_NO_MODAL]
    });

    const createHost = createHostFactory({
        component: IframeFieldComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        providers: [
            {
                provide: WINDOW,
                useValue: window
            }
        ]
    });

    describe('Component Initialization', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: new FormControl('')
                        }),
                        field: CUSTOM_FIELD_WITH_VARIABLES,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
        });

        /**
         * AC-209 — a Custom Field renders its Velocity inside an iframe, and ARIA cannot cross a
         * document boundary: nothing inside can be named from out here. The region itself becomes
         * the named thing.
         */
        it('should expose itself as a group named by the field label', () => {
            spectator.detectChanges();

            const widget = spectator.fixture.nativeElement.querySelector('dot-iframe-field');

            expect(widget.getAttribute('role')).toBe('group');
            // Read the variable off the component rather than the module-level mock: the mock is
            // faker-generated, so a fresh value is produced per instance.
            expect(widget.getAttribute('aria-labelledby')).toBe(
                'label-' + spectator.component.$field().variable
            );
        });

        it('should create', () => {
            expect(spectator.component).toBeTruthy();
        });

        it('should initialize with default values', () => {
            expect(spectator.component.$isFullscreen()).toBe(false);
            expect(spectator.component.$variables()).toEqual({});
        });
    });

    describe('Iframe Rendering', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITHOUT_MODAL.variable]: new FormControl('')
                        }),
                        field: CUSTOM_FIELD_WITHOUT_MODAL,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITHOUT_MODAL.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should render iframe with correct attributes', async () => {
            await spectator.fixture.whenStable();
            const iframe = spectator.query(byTestId('custom-field-iframe'));
            expect(spectator.component.$src()).not.toBe('');
            expect(iframe).toBeTruthy();
            expect(iframe?.getAttribute('src')).toContain('legacy-custom-field.jsp');
            expect(iframe?.getAttribute('title')).toContain('Content Type');
            expect(iframe?.classList.contains('legacy-custom-field__iframe')).toBe(true);
        });

        it('should render iframe when src is not empty', () => {
            // Test that when field and contentType are valid, iframe is rendered
            expect(spectator.component.$src()).not.toBe('');
            const iframe = spectator.query(byTestId('custom-field-iframe'));
            expect(iframe).toBeTruthy();
        });
    });

    describe('Loading state (#38884)', () => {
        const mountIframe = (field: DotCMSContentTypeField | null) => {
            const variable = (field ?? CUSTOM_FIELD_WITHOUT_MODAL).variable;

            return createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [variable]: new FormControl('')
                        }),
                        field,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
        };

        it('should be loading until the inline iframe fires load', () => {
            spectator = mountIframe(CUSTOM_FIELD_WITHOUT_MODAL);
            spectator.detectChanges();

            expect(spectator.component.$isLoading()).toBe(true);

            spectator.dispatchFakeEvent(byTestId('custom-field-iframe'), 'load');

            expect(spectator.component.$isLoading()).toBe(false);
        });

        // #38884 AC7: a page that never fires `load` (hung or blocked) must not keep the field
        // disabled.
        describe('when the page never loads', () => {
            beforeEach(() => vi.useFakeTimers());
            afterEach(() => vi.useRealTimers());

            it('should stop loading and report the error once the load timeout passes', () => {
                spectator = mountIframe(CUSTOM_FIELD_WITHOUT_MODAL);
                spectator.detectChanges();

                vi.advanceTimersByTime(FIELD_LOAD_TIMEOUT_MS - 1);
                expect(spectator.component.$isLoading()).toBe(true);
                expect(spectator.component.$loadError()).toBeNull();

                vi.advanceTimersByTime(1);

                expect(spectator.component.$isLoading()).toBe(false);
                expect(spectator.component.$loadError()).toBe(CUSTOM_FIELD_LOAD_ERROR);
            });

            it('should clear the error when the page loads late', () => {
                spectator = mountIframe(CUSTOM_FIELD_WITHOUT_MODAL);
                spectator.detectChanges();
                vi.advanceTimersByTime(FIELD_LOAD_TIMEOUT_MS);

                spectator.dispatchFakeEvent(byTestId('custom-field-iframe'), 'load');

                expect(spectator.component.$loadError()).toBeNull();
            });

            it('should not time out once the page has loaded', () => {
                spectator = mountIframe(CUSTOM_FIELD_WITHOUT_MODAL);
                spectator.detectChanges();

                spectator.dispatchFakeEvent(byTestId('custom-field-iframe'), 'load');
                expect(vi.getTimerCount()).toBe(0);
                vi.advanceTimersByTime(FIELD_LOAD_TIMEOUT_MS);

                expect(spectator.component.$loadError()).toBeNull();
            });

            it('should cancel the timeout when the field is destroyed', () => {
                spectator = mountIframe(CUSTOM_FIELD_WITHOUT_MODAL);
                spectator.detectChanges();
                expect(vi.getTimerCount()).toBe(1);

                spectator.fixture.destroy();

                expect(vi.getTimerCount()).toBe(0);
            });
        });

        it('should not be loading when the field opens in a modal', () => {
            spectator = mountIframe(CUSTOM_FIELD_WITH_VARIABLES);
            spectator.detectChanges();

            expect(spectator.component.$isLoading()).toBe(false);
        });

        it('should not be loading when there is no iframe to load', () => {
            spectator = mountIframe(null);
            spectator.detectChanges();

            expect(spectator.component.$isLoading()).toBe(false);
        });
    });

    describe('URL Generation', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: new FormControl('')
                        }),
                        field: CUSTOM_FIELD_WITH_VARIABLES,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should compute correct src url with all parameters', () => {
            expect(spectator.component.$src()).toContain('legacy-custom-field.jsp');
            expect(spectator.component.$src()).toContain(`variable=${MOCK_CONTENT_TYPE_NAME}`);
            expect(spectator.component.$src()).toContain(
                `field=${CUSTOM_FIELD_WITH_VARIABLES.variable}`
            );
            expect(spectator.component.$src()).toContain(`inode=${MOCK_INODE}`);
            expect(spectator.component.$src()).toContain('modal=true');
        });

        it('should compute src url when field is valid', () => {
            // Test that when field is valid, src is computed correctly
            // The null field case is tested in the "Null Field Handling" describe block
            expect(spectator.component.$src()).not.toBe('');
            expect(spectator.component.$src()).toContain('legacy-custom-field.jsp');
        });
    });

    describe('Null Field Handling', () => {
        it('should not render iframe when field is null from start', () => {
            const nullFieldSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITHOUT_MODAL.variable]: new FormControl('')
                        }),
                        field: null,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITHOUT_MODAL.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            nullFieldSpectator.detectChanges();

            const iframe = nullFieldSpectator.query(byTestId('custom-field-iframe'));
            expect(iframe).toBeFalsy();
            expect(nullFieldSpectator.component.$src()).toBe('');
        });

        it('should return empty string when field is null from start', () => {
            const nullFieldSpectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: new FormControl('')
                        }),
                        field: null,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            nullFieldSpectator.detectChanges();

            expect(nullFieldSpectator.component.$src()).toBe('');
        });
    });

    describe('URL Generation with null contentType', () => {
        it('should return empty string when contentType is null', () => {
            const field = createFakeCustomField({
                fieldVariables: [CUSTOM_FIELD_OPTIONS]
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [field.variable]: new FormControl('')
                        }),
                        field: field,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [field.variable]: ''
                        }),
                        contentTypeVariable: null
                    }
                }
            );
            spectator.detectChanges();

            expect(spectator.component.$src()).toBe('');
        });

        it('should include modal parameter when showAsModal is true', () => {
            const field = createFakeCustomField({
                fieldVariables: [CUSTOM_FIELD_OPTIONS]
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [field.variable]: new FormControl('')
                        }),
                        field: field,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [field.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();

            expect(spectator.component.$src()).toContain('modal=true');
        });
    });

    describe('Fullscreen Functionality', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: new FormControl('')
                        }),
                        field: CUSTOM_FIELD_WITH_VARIABLES,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should show close button only in fullscreen mode', async () => {
            await spectator.fixture.whenStable();
            expect(spectator.query('p-button[icon="pi pi-times"]')).toBeFalsy();

            spectator.component.$isFullscreen.set(true);
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            expect(spectator.query('p-button[icon="pi pi-times"]')).toBeTruthy();
        });

        it('should exit fullscreen when close button is clicked', async () => {
            await spectator.fixture.whenStable();
            spectator.component.$isFullscreen.set(true);
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            const closeButton = spectator.query('p-button[icon="pi pi-times"]');
            spectator.click(closeButton);

            expect(spectator.component.$isFullscreen()).toBe(false);
        });
    });

    describe('Message Handling', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: new FormControl('')
                        }),
                        field: CUSTOM_FIELD_WITH_VARIABLES,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should handle window message for toggling fullscreen', () => {
            const initialState = spectator.component.$isFullscreen();
            window.dispatchEvent(
                new MessageEvent('message', {
                    data: { type: 'toggleFullscreen' },
                    origin: window.location.origin
                })
            );
            expect(spectator.component.$isFullscreen()).toBe(!initialState);
        });

        it('should ignore messages from unauthorized origins', () => {
            const initialState = spectator.component.$isFullscreen();
            window.dispatchEvent(
                new MessageEvent('message', {
                    data: { type: 'toggleFullscreen' },
                    origin: 'https://unauthorized.com'
                })
            );
            expect(spectator.component.$isFullscreen()).toBe(initialState);
        });

        it('should ignore messages with unknown types', () => {
            const initialState = spectator.component.$isFullscreen();
            window.dispatchEvent(
                new MessageEvent('message', {
                    data: { type: 'unknownType' },
                    origin: window.location.origin
                })
            );
            expect(spectator.component.$isFullscreen()).toBe(initialState);
        });

        it('should handle iframe resize messages', () => {
            const iframe = spectator.query(byTestId('custom-field-iframe')) as HTMLIFrameElement;
            if (!iframe) return;

            const initialHeight = iframe.style.height;
            window.dispatchEvent(
                new MessageEvent('message', {
                    data: { type: 'dotcms:iframe:resize', height: 500 },
                    origin: window.location.origin
                })
            );

            expect(iframe.style.height).toBe('500px');
            expect(iframe.style.height).not.toBe(initialHeight);
        });

        it('should ignore resize messages when showAsModal is true', () => {
            const fieldWithModal = {
                ...CUSTOM_FIELD_WITH_VARIABLES,
                fieldVariables: [
                    ...CUSTOM_FIELD_WITH_VARIABLES.fieldVariables,
                    {
                        key: 'showAsModal',
                        value: 'true',
                        id: 'showAsModal',
                        fieldId: '123',
                        clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
                    }
                ]
            };

            spectator.setHostInput('field', fieldWithModal);
            spectator.detectChanges();

            const iframe = spectator.query(
                byTestId('custom-field-modal-iframe')
            ) as HTMLIFrameElement;
            if (!iframe) return;

            const initialHeight = iframe.style.height;
            window.dispatchEvent(
                new MessageEvent('message', {
                    data: { type: 'dotcms:iframe:resize', height: 500 },
                    origin: window.location.origin
                })
            );

            // Height should not change in modal mode
            expect(iframe.style.height).toBe(initialHeight);
        });
    });

    describe('Form Bridge Integration', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: new FormControl('')
                        }),
                        field: CUSTOM_FIELD_WITH_VARIABLES,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [CUSTOM_FIELD_WITH_VARIABLES.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should send form loaded message on iframe load', async () => {
            await spectator.fixture.whenStable();
            // In modal mode, we need to open the modal first to get the iframe
            spectator.component.$showModal.set(true);
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();
            const deferBlocks = await spectator.fixture.getDeferBlocks();
            await deferBlocks[0].render(DeferBlockState.Complete);

            const iframe = spectator.query(
                byTestId('custom-field-modal-iframe')
            ) as HTMLIFrameElement;
            if (!iframe || !iframe.contentWindow) return;

            const postMessageSpy = vi.spyOn(iframe.contentWindow, 'postMessage');
            spectator.component.onIframeLoad();

            expect(postMessageSpy).toHaveBeenCalledWith(
                { type: 'dotcms:form:loaded' },
                window.location.origin
            );
        });

        it('should initialize variables on iframe load', async () => {
            await spectator.fixture.whenStable();
            // In modal mode, we need to open the modal first to get the iframe
            spectator.component.$showModal.set(true);
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.detectChanges();
            const deferBlocks = await spectator.fixture.getDeferBlocks();
            await deferBlocks[0].render(DeferBlockState.Complete);

            // Now we can call onIframeLoad since the iframe exists in the modal
            spectator.component.onIframeLoad();

            expect(spectator.component.$variables()).toEqual({
                customFieldOptions: '{"showAsModal": true,"width": "398px", "height": "650px"}'
            });
        });
    });

    // #38858 T-D1b: events inside the iframe never reach the edit-content form, so the field
    // forwards them on its own element, where the form's per-field latch sees them.
    describe('Interactions inside the iframe (#38858)', () => {
        let received: Mock<(detail: FieldInteractionDetail) => void>;

        /**
         * jsdom can't make a trusted event, and the field forwards only those by default. The
         * tests of the author's events stand in a filter that accepts the event, as a real one by
         * the author would be.
         */
        const ACCEPT_EVERY_EVENT: Provider = {
            provide: FIELD_AUTHOR_EVENT_FILTER,
            useValue: () => true
        };

        const iframeDocument = () =>
            (spectator.query(byTestId('custom-field-iframe')) as HTMLIFrameElement)
                .contentDocument as Document;

        /** An input inside the custom field's own document, as its VTL renders one. */
        const inputInIframe = (doc: Document = iframeDocument()) => {
            // jsdom never loads the iframe's `src`, so its document is still empty.
            const root = doc.documentElement ?? doc.appendChild(doc.createElement('html'));
            const input = doc.createElement('input');
            root.appendChild(input);

            return input;
        };

        /** Renders the field and records what it forwards. */
        const render = (providers: Provider[] = []) => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [CUSTOM_FIELD_WITHOUT_MODAL.variable]: new FormControl('')
                        }),
                        field: CUSTOM_FIELD_WITHOUT_MODAL,
                        contentlet: createFakeContentlet({ inode: MOCK_INODE }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    },
                    providers
                }
            );
            spectator.detectChanges();

            received = vi.fn<(detail: FieldInteractionDetail) => void>();
            spectator.element.addEventListener(FIELD_INTERACTION_EVENT, (event) =>
                received((event as CustomEvent<FieldInteractionDetail>).detail)
            );
        };

        describe('events by the author', () => {
            beforeEach(() => render([ACCEPT_EVERY_EVENT]));

            it('should forward an input inside the iframe to the field element, bubbling', () => {
                spectator.component.onIframeLoad();

                inputInIframe().dispatchEvent(new Event('input', { bubbles: true }));

                expect(received).toHaveBeenCalledWith({ type: 'input' });
            });

            it('should forward the key of a keydown, so navigation keys can be told apart', () => {
                spectator.component.onIframeLoad();

                inputInIframe().dispatchEvent(
                    new KeyboardEvent('keydown', { key: 'a', bubbles: true })
                );

                expect(received).toHaveBeenCalledWith({ type: 'keydown', key: 'a' });
            });

            it('should forward each event once after the iframe loads again', () => {
                spectator.component.onIframeLoad();
                spectator.component.onIframeLoad();

                inputInIframe().dispatchEvent(new Event('pointerdown', { bubbles: true }));

                expect(received).toHaveBeenCalledTimes(1);
            });

            it('should stop forwarding once the field is destroyed', () => {
                spectator.component.onIframeLoad();
                const input = inputInIframe();

                spectator.component.ngOnDestroy();
                input.dispatchEvent(new Event('input', { bubbles: true }));

                expect(received).not.toHaveBeenCalled();
            });
        });

        describe('events a script dispatches', () => {
            beforeEach(() => render());

            // #38858 review: the legacy bridge (field-interceptors.js) dispatches `input` and
            // `change` after Angular writes a value into the field. That is no edit by the author.
            it('should not forward an input or change a script dispatched, as the bridge does', () => {
                spectator.component.onIframeLoad();
                const input = inputInIframe();

                input.dispatchEvent(new Event('input', { bubbles: true }));
                input.dispatchEvent(new Event('change', { bubbles: true }));

                expect(received).not.toHaveBeenCalled();
            });
        });
    });

    describe('Modal Mode', () => {
        const fieldWithModal = {
            ...CUSTOM_FIELD_WITH_VARIABLES,
            fieldVariables: [
                ...CUSTOM_FIELD_WITH_VARIABLES.fieldVariables,
                {
                    key: 'showAsModal',
                    value: 'true',
                    id: 'showAsModal',
                    fieldId: '123',
                    clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
                }
            ]
        };

        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-iframe-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithModal.variable]: new FormControl('')
                        }),
                        field: fieldWithModal,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithModal.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should render input and button instead of iframe', async () => {
            await spectator.fixture.whenStable();
            const input = spectator.query(`[data-testId="${fieldWithModal.variable}"]`);
            const button = spectator.query(byTestId('custom-field-show-button'));
            const iframe = spectator.query(byTestId('custom-field-iframe'));

            expect(input).toBeTruthy();
            expect(button).toBeTruthy();
            expect(iframe).toBeFalsy();
        });

        it('should open modal when button is clicked', async () => {
            await spectator.fixture.whenStable();
            const button = spectator.query(byTestId('custom-field-show-button'));
            expect(spectator.component.$showModal()).toBe(false);

            spectator.click(button);
            spectator.detectChanges();

            expect(spectator.component.$showModal()).toBe(true);
        });

        it('should render iframe inside modal when modal is open', async () => {
            await spectator.fixture.whenStable();
            expect(spectator.component.$showModal()).toBe(false);

            spectator.component.$showModal.set(true);
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            // Render the @defer block (modal + iframe) using Angular's defer testing API
            const deferBlocks = await spectator.fixture.getDeferBlocks();
            await deferBlocks[0].render(DeferBlockState.Complete);
            spectator.detectChanges();

            expect(spectator.component.$showModal()).toBe(true);

            const modalDialog = spectator.query(byTestId('custom-field-modal'));
            expect(modalDialog).toBeTruthy();

            const modalIframe = spectator.query(byTestId('custom-field-modal-iframe'));
            expect(modalIframe).toBeTruthy();
        });

        it('should close modal when done button is clicked', async () => {
            await spectator.fixture.whenStable();
            spectator.component.$showModal.set(true);
            spectator.detectChanges();
            await spectator.fixture.whenStable();

            const deferBlocks = await spectator.fixture.getDeferBlocks();
            await deferBlocks[0].render(DeferBlockState.Complete);
            spectator.detectChanges();

            const doneButtonComponent = spectator.query('p-button[label="Done"]');
            if (doneButtonComponent) {
                // Get the actual button element inside PrimeNG component
                const actualButton = doneButtonComponent.querySelector(
                    'button'
                ) as HTMLButtonElement;
                if (actualButton) {
                    spectator.click(actualButton);
                    spectator.detectChanges();

                    expect(spectator.component.$showModal()).toBe(false);
                } else {
                    // Fallback: trigger the onClick handler directly
                    spectator.triggerEventHandler('p-button', 'onClick', null);
                    spectator.detectChanges();
                    expect(spectator.component.$showModal()).toBe(false);
                }
            }
        });
    });
});
