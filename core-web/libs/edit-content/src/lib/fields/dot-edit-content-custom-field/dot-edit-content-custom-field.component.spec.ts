import { byTestId, createHostFactory, SpectatorHost } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';

import { DotRenderModes, NEW_RENDER_MODE_VARIABLE_KEY } from '@dotcms/dotcms-models';
import { DotMessagePipe as RealDotMessagePipe } from '@dotcms/ui';
import { WINDOW } from '@dotcms/utils';
import { createFakeContentlet, createFakeCustomField, DotMessagePipe } from '@dotcms/utils-testing';

import { IframeFieldComponent } from './components/iframe-field/iframe-field.component';
import { NativeFieldComponent } from './components/native-field/native-field.component';
import { DotEditContentCustomFieldComponent } from './dot-edit-content-custom-field.component';

import { DotEditContentStore } from '../../store/edit-content.store';
import { DotCardFieldContentComponent } from '../dot-card-field/components/dot-card-field-content.component';
import { DotCardFieldComponent } from '../dot-card-field/dot-card-field.component';
import { CUSTOM_FIELD_LOAD_ERROR, FIELD_LOAD_TIMEOUT_MS } from '../shared/field-loading.util';
import { expectFieldLoading } from '../shared/testing/field-loading.testing';

const MOCK_CONTENT_TYPE_NAME = 'test';
const MOCK_INODE = 'test-inode';

/** Flipped by tests that need the required error to surface (#37464 gates it on save). */
const submitAttempted = signal(false);
/** The store's `isFormEditable`: false while loading, saving or without permission. */
const formEditable = signal(true);

describe('DotEditContentCustomFieldComponent', () => {
    beforeEach(() => {
        submitAttempted.set(false);
        formEditable.set(true);
    });

    let spectator: SpectatorHost<DotEditContentCustomFieldComponent>;

    const FIELD_VARIABLES = {
        height: '300px',
        width: '100%'
    };

    const CUSTOM_FIELD_WITH_VARIABLES = createFakeCustomField({
        fieldVariables: Object.entries(FIELD_VARIABLES).map(([key, value]) => ({
            key,
            value,
            id: key,
            fieldId: '123',
            clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
        }))
    });

    const createHost = createHostFactory({
        component: DotEditContentCustomFieldComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        componentMocks: [DotCardFieldComponent, DotCardFieldContentComponent],
        providers: [
            {
                provide: WINDOW,
                useValue: window
            },
            {
                provide: DotEditContentStore,
                useValue: {
                    setFieldLoading: vi.fn(),
                    hasAttemptedSubmit: submitAttempted,
                    isFormEditable: formEditable,
                    setFieldVisibility: vi.fn()
                }
            }
        ]
    });

    describe('Component Initialization', () => {
        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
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

        it('should create', () => {
            expect(spectator.component).toBeTruthy();
        });

        it('should compute render mode as IFRAME by default', () => {
            expect(spectator.component.$renderMode()).toBe(DotRenderModes.IFRAME);
            expect(spectator.component.$isIframeStrategy()).toBe(true);
        });

        // The backend reads the variable case-insensitively and trimmed (ContentTypeHelper), and
        // only renders `rendered` HTML for component mode. Reading it any other way here makes the
        // two disagree: `IFRAME` would mount the native component with nothing to show.
        it.each([
            ['IFRAME', DotRenderModes.IFRAME],
            [' iframe ', DotRenderModes.IFRAME],
            ['COMPONENT', DotRenderModes.COMPONENT],
            [' component ', DotRenderModes.COMPONENT]
        ])('should read newRenderMode %p as %p', (value, expected) => {
            const field = createFakeCustomField({
                fieldVariables: [
                    {
                        key: NEW_RENDER_MODE_VARIABLE_KEY,
                        value,
                        id: NEW_RENDER_MODE_VARIABLE_KEY,
                        fieldId: '123',
                        clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
                    }
                ]
            });

            spectator.setHostInput({ field });
            spectator.detectChanges();

            expect(spectator.component.$renderMode()).toBe(expected);
        });
    });

    describe('Render Mode Computation', () => {
        it('should return IFRAME when field has no fieldVariables or is null', () => {
            // Note: Template cannot handle null field, but the computed logic does
            // This test verifies the default behavior (no fieldVariables = IFRAME)
            // which is equivalent to the null case handled by the computed
            const fieldWithoutVariables = createFakeCustomField({
                fieldVariables: []
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithoutVariables.variable]: new FormControl('')
                        }),
                        field: fieldWithoutVariables,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithoutVariables.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();

            expect(spectator.component.$renderMode()).toBe(DotRenderModes.IFRAME);
            expect(spectator.component.$isIframeStrategy()).toBe(true);
        });

        it('should return IFRAME when newRenderMode variable is not set', () => {
            const field = createFakeCustomField();

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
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

            expect(spectator.component.$renderMode()).toBe(DotRenderModes.IFRAME);
            expect(spectator.component.$isIframeStrategy()).toBe(true);
        });

        it('should return COMPONENT when newRenderMode is set to component', () => {
            const fieldWithComponentMode = createFakeCustomField({
                fieldVariables: [
                    {
                        key: NEW_RENDER_MODE_VARIABLE_KEY,
                        value: DotRenderModes.COMPONENT,
                        id: NEW_RENDER_MODE_VARIABLE_KEY,
                        fieldId: '123',
                        clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
                    }
                ]
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithComponentMode.variable]: new FormControl('')
                        }),
                        field: fieldWithComponentMode,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithComponentMode.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();

            expect(spectator.component.$renderMode()).toBe(DotRenderModes.COMPONENT);
            expect(spectator.component.$isIframeStrategy()).toBe(false);
        });

        it('should return IFRAME when newRenderMode is set to iframe', () => {
            const fieldWithIframeMode = createFakeCustomField({
                fieldVariables: [
                    {
                        key: NEW_RENDER_MODE_VARIABLE_KEY,
                        value: DotRenderModes.IFRAME,
                        id: NEW_RENDER_MODE_VARIABLE_KEY,
                        fieldId: '123',
                        clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
                    }
                ]
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithIframeMode.variable]: new FormControl('')
                        }),
                        field: fieldWithIframeMode,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithIframeMode.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();

            expect(spectator.component.$renderMode()).toBe(DotRenderModes.IFRAME);
            expect(spectator.component.$isIframeStrategy()).toBe(true);
        });
    });

    describe('Conditional Rendering', () => {
        it('should render IframeFieldComponent when render mode is IFRAME', () => {
            const field = createFakeCustomField();

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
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

            const iframeField = spectator.query(IframeFieldComponent);
            const nativeField = spectator.query(NativeFieldComponent);

            expect(iframeField).toBeTruthy();
            expect(nativeField).toBeFalsy();
        });

        it('should render NativeFieldComponent when render mode is COMPONENT', () => {
            const fieldWithComponentMode = createFakeCustomField({
                fieldVariables: [
                    {
                        key: NEW_RENDER_MODE_VARIABLE_KEY,
                        value: DotRenderModes.COMPONENT,
                        id: NEW_RENDER_MODE_VARIABLE_KEY,
                        fieldId: '123',
                        clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
                    }
                ]
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithComponentMode.variable]: new FormControl('')
                        }),
                        field: fieldWithComponentMode,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithComponentMode.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();

            const iframeField = spectator.query(IframeFieldComponent);
            const nativeField = spectator.query(NativeFieldComponent);

            expect(iframeField).toBeFalsy();
            expect(nativeField).toBeTruthy();
        });
    });

    // #38858 QA-3.5: the iframe and the native custom field write through the bridge, which
    // ignores the control's disabled state, so typing during a save reached the control and was
    // then overwritten by the saved content. The field's content must not take input while the
    // form is not editable, in either render mode.
    describe('while the form is not editable', () => {
        const componentMode = {
            key: NEW_RENDER_MODE_VARIABLE_KEY,
            value: DotRenderModes.COMPONENT,
            id: NEW_RENDER_MODE_VARIABLE_KEY,
            fieldId: '123',
            clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
        };

        const mount = (fieldVariables: (typeof componentMode)[]) => {
            const field = createFakeCustomField({ fieldVariables });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({ [field.variable]: new FormControl('') }),
                        field,
                        contentlet: createFakeContentlet({ inode: MOCK_INODE })
                    }
                }
            );
            spectator.detectChanges();
        };

        const content = () => spectator.query(byTestId('custom-field-content')) as HTMLElement;

        it.each([
            ['iframe', []],
            ['native', [componentMode]]
        ])('should make the %s field inert and look disabled', (_mode, fieldVariables) => {
            mount(fieldVariables);

            formEditable.set(false);
            spectator.detectChanges();

            expect(content().hasAttribute('inert')).toBe(true);
            expect(content().classList).toContain('opacity-(--p-disabled-opacity)');
        });

        it.each([
            ['iframe', []],
            ['native', [componentMode]]
        ])(
            'should take input again in the %s field once the form is editable',
            (_mode, fieldVariables) => {
                mount(fieldVariables);
                formEditable.set(false);
                spectator.detectChanges();

                formEditable.set(true);
                spectator.detectChanges();

                expect(content().hasAttribute('inert')).toBe(false);
                expect(content().classList).not.toContain('opacity-(--p-disabled-opacity)');
            }
        );
    });

    describe('Loading state (#38884)', () => {
        const componentMode = {
            key: NEW_RENDER_MODE_VARIABLE_KEY,
            value: DotRenderModes.COMPONENT,
            id: NEW_RENDER_MODE_VARIABLE_KEY,
            fieldId: '123',
            clazz: 'com.dotcms.contenttype.model.field.ImmutableFieldVariable'
        };

        const mount = (fieldVariables: (typeof componentMode)[], rendered?: string) => {
            const field = createFakeCustomField({ fieldVariables, rendered });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
                        [field]="field"
                        [contentlet]="contentlet"
                        contentType="blog" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({ [field.variable]: new FormControl('') }),
                        field,
                        contentlet: createFakeContentlet({ inode: MOCK_INODE })
                    }
                }
            );
            spectator.detectChanges();
        };

        const control = () => spectator.query(byTestId('custom-field-control')) as HTMLElement;
        /** Fires the rendered iframe's `load`, as the browser does once its page has loaded. */
        const loadIframe = () => {
            const iframe = spectator.query(byTestId('custom-field-iframe'));

            expect(iframe, 'the custom field iframe renders').toBeTruthy();
            spectator.dispatchFakeEvent(iframe as Element, 'load');
        };

        /** A custom field's loading state: a skeleton, announced, over its inert control. */
        const SKELETON = {
            status: true,
            skeleton: 'custom-field-skeleton',
            inert: 'custom-field-control'
        } as const;

        it('should show a skeleton and keep the iframe unreachable until its page loads', () => {
            mount([]);

            expectFieldLoading(spectator, { ...SKELETON, busy: true });
        });

        it('should show the iframe field once its page loads', () => {
            mount([]);

            loadIframe();
            spectator.detectChanges();

            expectFieldLoading(spectator, { ...SKELETON, busy: false });
        });

        // #38884 AC7: a page that never loads ends the loading state with a message.
        it('should show the field and a load error when its page never loads', () => {
            vi.useFakeTimers();
            try {
                mount([]);
                expect(spectator.query(byTestId('field-load-error'))).toBeNull();

                vi.advanceTimersByTime(FIELD_LOAD_TIMEOUT_MS);
                spectator.detectChanges();

                expectFieldLoading(spectator, { ...SKELETON, busy: false });
                expect(spectator.query(byTestId('field-load-error'))).toHaveText(
                    CUSTOM_FIELD_LOAD_ERROR
                );
            } finally {
                vi.useRealTimers();
            }
        });

        it('should keep the skeleton while a native field script loads, then show the field', async () => {
            mount([componentMode], '<div></div><script src="/lib/picker.js"></script>');
            await spectator.fixture.whenStable();
            spectator.flushEffects();
            spectator.detectChanges();

            expectFieldLoading(spectator, { ...SKELETON, busy: true });

            control().querySelector('script')?.dispatchEvent(new Event('load'));
            await spectator.fixture.whenStable();
            await Promise.resolve();
            spectator.detectChanges();

            expectFieldLoading(spectator, { ...SKELETON, busy: false });
        });

        it('should not show a skeleton for a native field without a template', async () => {
            mount([componentMode], '');
            await spectator.fixture.whenStable();
            spectator.flushEffects();
            spectator.detectChanges();

            expectFieldLoading(spectator, { ...SKELETON, busy: false });
        });

        it('should look like today once ready and the form is not editable', () => {
            mount([]);
            loadIframe();
            formEditable.set(false);
            spectator.detectChanges();

            const content = spectator.query(byTestId('custom-field-content')) as HTMLElement;

            expectFieldLoading(spectator, { ...SKELETON, busy: false });
            expect(content.hasAttribute('inert')).toBe(true);
            expect(content.getAttribute('aria-disabled')).toBe('true');
        });
    });

    describe('Required Validation', () => {
        // This block uses a separate factory that does NOT mock DotCardFieldComponent
        // because the inline error message is content-projected through it.
        const createHostNoMocks = createHostFactory({
            component: DotEditContentCustomFieldComponent,
            imports: [ReactiveFormsModule],
            detectChanges: false,
            // Replace the real DotMessagePipe with the test pipe that returns the i18n key as-is.
            overrideComponents: [
                [
                    DotEditContentCustomFieldComponent,
                    {
                        remove: { imports: [RealDotMessagePipe] },
                        add: { imports: [DotMessagePipe] }
                    }
                ]
            ],
            providers: [
                {
                    provide: WINDOW,
                    useValue: window
                },
                {
                    provide: DotEditContentStore,
                    useValue: {
                        setFieldLoading: vi.fn(),
                        hasAttemptedSubmit: submitAttempted,
                        setFieldVisibility: vi.fn()
                    }
                }
            ]
        });

        const REQUIRED_FIELD = { ...createFakeCustomField(), required: true };

        const renderRequiredField = (initialValue = '') => {
            const formGroup = new FormGroup({
                [REQUIRED_FIELD.variable]: new FormControl(initialValue, Validators.required)
            });

            spectator = createHostNoMocks(
                `<form [formGroup]="formGroup">
                    <dot-edit-content-custom-field
                        [field]="field"
                        [contentlet]="contentlet"
                        [contentType]="contentTypeVariable" />
                </form>`,
                {
                    hostProps: {
                        formGroup,
                        field: REQUIRED_FIELD,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [REQUIRED_FIELD.variable]: ''
                        }),
                        contentTypeVariable: MOCK_CONTENT_TYPE_NAME
                    }
                }
            );
            spectator.detectChanges();
            spectator.flushEffects();

            return formGroup;
        };

        it('should not render the inline error before the control is touched', () => {
            renderRequiredField();

            expect(spectator.query('small.p-field-error')).toBeNull();
        });

        it('should render the inline error once a save has been attempted (#37464)', () => {
            const formGroup = renderRequiredField();

            const control = formGroup.get(REQUIRED_FIELD.variable);
            control.setErrors({ required: true });
            // Touching no longer surfaces the error: it is gated on a save or publish attempt.
            control.markAsTouched();
            submitAttempted.set(true);
            spectator.detectChanges();

            const errorEl = spectator.query('small.p-field-error');
            expect(errorEl).toBeTruthy();
            expect(errorEl.textContent.trim()).toBe('dot.edit.content.form.field.required');
        });

        it('should remove the inline error after the field receives a valid value', () => {
            const formGroup = renderRequiredField();
            submitAttempted.set(true);

            const control = formGroup.get(REQUIRED_FIELD.variable);
            control.setErrors({ required: true });
            control.markAsTouched();
            spectator.detectChanges();

            expect(spectator.query('small.p-field-error')).toBeTruthy();

            control.setValue('something');
            control.setErrors(null);
            spectator.detectChanges();

            expect(spectator.query('small.p-field-error')).toBeNull();
        });
    });
});
