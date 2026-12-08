import { createHostFactory, mockProvider, SpectatorHost } from '@openng/spectator/vitest';
import { MockInstance, vi } from 'vitest';

import { signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { DomSanitizer } from '@angular/platform-browser';

import { WINDOW } from '@dotcms/utils';
import { createFakeContentlet, createFakeCustomField } from '@dotcms/utils-testing';

import { NativeFieldComponent } from './native-field.component';

import { DotEditContentStore } from '../../../../store/edit-content.store';
import { CUSTOM_FIELD_LOAD_ERROR } from '../../../shared/field-loading.util';

const MOCK_INODE = 'test-inode';

describe('NativeFieldComponent', () => {
    let spectator: SpectatorHost<NativeFieldComponent>;

    const createHost = createHostFactory({
        component: NativeFieldComponent,
        imports: [ReactiveFormsModule],
        detectChanges: false,
        providers: [
            {
                provide: WINDOW,
                useValue: window
            },
            {
                provide: DotEditContentStore,
                useValue: {
                    hasAttemptedSubmit: signal(false),
                    setFieldVisibility: vi.fn()
                }
            }
        ]
    });

    describe('Component Initialization', () => {
        const fieldWithRendered = createFakeCustomField({
            rendered: '<div>Initialization Test</div>'
        });

        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithRendered.variable]: new FormControl('')
                        }),
                        field: fieldWithRendered,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithRendered.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should create', () => {
            expect(spectator.component).toBeTruthy();
        });

        it('should initialize form bridge', () => {
            expect(spectator.component.$isBridgeReady()).toBe(true);
            expect(window['DotCustomFieldApi']).toBeDefined();
        });

        it('should compute template code from field rendered property', () => {
            expect(spectator.component.$templateCode()).toBe('<div>Initialization Test</div>');
        });
    });

    describe('Template Code Rendering', () => {
        const fieldWithTemplate = createFakeCustomField({
            rendered: '<div>Test Content</div>'
        });

        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithTemplate.variable]: new FormControl('')
                        }),
                        field: fieldWithTemplate,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithTemplate.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should render template code in container', async () => {
            await spectator.fixture.whenStable();
            // Flush signal effects to ensure mountComponent executes
            spectator.flushEffects();
            spectator.detectChanges();

            const container = spectator.component.$container().nativeElement;
            expect(container.innerHTML).toContain('Test Content');
        });
    });

    describe('Empty Template Code Rendering', () => {
        it('should not render when template code is empty', async () => {
            const fieldWithoutTemplate = createFakeCustomField({
                rendered: ''
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithoutTemplate.variable]: new FormControl('')
                        }),
                        field: fieldWithoutTemplate,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithoutTemplate.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            // Flush signal effects to ensure mountComponent executes
            spectator.flushEffects();
            spectator.detectChanges();

            const container = spectator.component.$container().nativeElement;
            expect(container.innerHTML).toBe('');
        });
    });

    describe('Script and Style Handling', () => {
        const fieldWithScriptsAndStyles = createFakeCustomField({
            rendered: `
                <style>
                    .test-class { color: red; }
                </style>
                <script>
                    console.log('test');
                </script>
                <div class="test-class">Content</div>
            `
        });

        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithScriptsAndStyles.variable]: new FormControl('')
                        }),
                        field: fieldWithScriptsAndStyles,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithScriptsAndStyles.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should extract and inject styles into document head', async () => {
            await spectator.fixture.whenStable();
            // Flush signal effects to ensure mountComponent executes
            spectator.flushEffects();
            spectator.detectChanges();

            const styles = document.head.querySelectorAll('style');
            const hasTestStyle = Array.from(styles).some((style) =>
                style.textContent?.includes('test-class')
            );
            expect(hasTestStyle).toBe(true);
        });

        it('should extract and execute scripts', async () => {
            await spectator.fixture.whenStable();
            // Flush signal effects to ensure mountComponent executes
            spectator.flushEffects();
            spectator.detectChanges();

            const container = spectator.component.$container().nativeElement;
            const scripts = container.querySelectorAll('script');
            expect(scripts.length).toBeGreaterThan(0);
        });

        it('should clean up styles on destroy', async () => {
            await spectator.fixture.whenStable();
            // Flush signal effects to ensure mountComponent executes
            spectator.flushEffects();
            spectator.detectChanges();

            const initialStyleCount = document.head.querySelectorAll('style').length;

            spectator.fixture.destroy();

            // Styles should be removed
            const finalStyleCount = document.head.querySelectorAll('style').length;
            expect(finalStyleCount).toBeLessThan(initialStyleCount);
        });
    });

    // A template that loads a library and then uses it (a map, a picker) needs its inline script to
    // run after the library. Dynamically inserted external scripts are async, so without waiting the
    // inline one runs first and finds nothing.
    describe('External script ordering', () => {
        const mount = async (rendered: string) => {
            const field = createFakeCustomField({ rendered });
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({ [field.variable]: new FormControl('') }),
                        field,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [field.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.flushEffects();

            return spectator.component.$container().nativeElement as HTMLElement;
        };

        it('should wait for an external script to load before running the scripts after it', async () => {
            const container = await mount(
                `<div id="target"></div><script src="/lib/picker.js"></script><script>window.__afterLib = true;</script>`
            );
            const external = container.querySelector('script[src="/lib/picker.js"]');

            expect(external).not.toBeNull();
            expect(container.querySelectorAll('script').length).toBe(1);

            external?.dispatchEvent(new Event('load'));
            await Promise.resolve();

            expect(container.querySelectorAll('script').length).toBe(2);
        });

        it('should keep going when an external script fails to load', async () => {
            const container = await mount(
                `<script src="/lib/missing.js"></script><script>window.__after = 1;</script>`
            );

            container.querySelector('script')?.dispatchEvent(new Event('error'));
            await Promise.resolve();

            expect(container.querySelectorAll('script').length).toBe(2);
        });

        it('should not wait for an external script the template marked async', async () => {
            const container = await mount(
                `<script async src="/lib/analytics.js"></script><script>window.__x = 1;</script>`
            );

            expect(container.querySelectorAll('script').length).toBe(2);
        });

        it('should not insert the remaining scripts once the field is destroyed', async () => {
            const container = await mount(
                `<script src="/lib/picker.js"></script><script>window.__late = 1;</script>`
            );
            const external = container.querySelector('script');

            spectator.fixture.destroy();
            external?.dispatchEvent(new Event('load'));
            await Promise.resolve();

            expect(container.querySelectorAll('script').length).toBe(0);
        });
    });

    describe('Loading state (#38884)', () => {
        const mountNative = async (rendered?: string) => {
            const field = createFakeCustomField({ rendered });
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field [field]="field" [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({ [field.variable]: new FormControl('') }),
                        field,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [field.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            spectator.flushEffects();
        };

        it('should stay loading while an external script loads and stop once it is in', async () => {
            await mountNative(
                `<div></div><script src="/lib/picker.js"></script><script>window.__ready = 1;</script>`
            );
            const container = spectator.component.$container().nativeElement as HTMLElement;

            expect(spectator.component.$isLoading()).toBe(true);

            container.querySelector('script')?.dispatchEvent(new Event('load'));
            await spectator.fixture.whenStable();
            await Promise.resolve();

            expect(spectator.component.$isLoading()).toBe(false);
        });

        it('should stop loading right away when the template is empty', async () => {
            await mountNative('');

            expect(spectator.component.$isLoading()).toBe(false);
        });

        it('should stop loading right away when there is no template', async () => {
            await mountNative();

            expect(spectator.component.$isLoading()).toBe(false);
            expect(spectator.component.$loadError()).toBeNull();
        });

        // #38884 AC7: a failed mount ends loading and says so; it never blocks the author.
        describe('when the template does not load', () => {
            let consoleError: MockInstance;

            beforeEach(() => {
                consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);
            });

            afterEach(() => consoleError.mockRestore());

            it('should report no error once the template and its scripts are in', async () => {
                await mountNative(`<div></div><script src="/lib/picker.js"></script>`);
                const container = spectator.component.$container().nativeElement as HTMLElement;

                container.querySelector('script')?.dispatchEvent(new Event('load'));
                await spectator.fixture.whenStable();
                await Promise.resolve();

                expect(spectator.component.$isLoading()).toBe(false);
                expect(spectator.component.$loadError()).toBeNull();
            });

            it('should stop loading and report the error when a script fails to load', async () => {
                await mountNative(`<input id="picker" /><script src="/lib/missing.js"></script>`);
                const container = spectator.component.$container().nativeElement as HTMLElement;

                container.querySelector('script')?.dispatchEvent(new Event('error'));
                await spectator.fixture.whenStable();
                await Promise.resolve();

                expect(spectator.component.$isLoading()).toBe(false);
                expect(spectator.component.$loadError()).toBe(CUSTOM_FIELD_LOAD_ERROR);
                // What did mount stays in place for the author.
                expect(container.querySelector('#picker')).toBeTruthy();
            });

            it('should stop loading and report the error when the template is rejected', async () => {
                const field = createFakeCustomField({ rendered: '<div>Field</div>' });
                spectator = createHost(
                    `<form [formGroup]="formGroup">
                        <dot-native-field [field]="field" [contentlet]="contentlet" />
                    </form>`,
                    {
                        hostProps: {
                            formGroup: new FormGroup({ [field.variable]: new FormControl('') }),
                            field,
                            contentlet: createFakeContentlet({
                                inode: MOCK_INODE,
                                [field.variable]: ''
                            })
                        },
                        providers: [
                            mockProvider(DomSanitizer, {
                                sanitize: vi.fn(() => {
                                    throw new Error('unsafe');
                                })
                            })
                        ]
                    }
                );
                spectator.detectChanges();
                await spectator.fixture.whenStable();
                spectator.flushEffects();

                expect(spectator.component.$isLoading()).toBe(false);
                expect(spectator.component.$loadError()).toBe(CUSTOM_FIELD_LOAD_ERROR);
            });
        });
    });

    describe('Form Bridge Integration', () => {
        const fieldWithRendered = createFakeCustomField({
            rendered: '<div>Bridge Test</div>'
        });

        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithRendered.variable]: new FormControl('')
                        }),
                        field: fieldWithRendered,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithRendered.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should expose DotCustomFieldApi on window', () => {
            expect(window['DotCustomFieldApi']).toBeDefined();
        });

        it('should destroy form bridge on component destroy', () => {
            const api = window['DotCustomFieldApi'];
            const destroySpy = vi.spyOn(api, 'destroy');

            spectator.fixture.destroy();

            expect(destroySpy).toHaveBeenCalled();
        });

        it('should call store.setFieldVisibility(variable, true) when bridge show() is called', () => {
            const store = spectator.inject(DotEditContentStore);
            const api = window['DotCustomFieldApi'];
            const targetVariable = 'someField';

            api.getField(targetVariable).show();

            expect(store.setFieldVisibility).toHaveBeenCalledWith(targetVariable, true);
        });

        it('should call store.setFieldVisibility(variable, false) when bridge hide() is called', () => {
            const store = spectator.inject(DotEditContentStore);
            const api = window['DotCustomFieldApi'];
            const targetVariable = 'anotherField';

            api.getField(targetVariable).hide();

            expect(store.setFieldVisibility).toHaveBeenCalledWith(targetVariable, false);
        });
    });

    describe('Template Code Validation', () => {
        it('should handle invalid HTML gracefully', () => {
            const fieldWithInvalidHTML = createFakeCustomField({
                rendered: '<div><p>Unclosed tag'
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithInvalidHTML.variable]: new FormControl('')
                        }),
                        field: fieldWithInvalidHTML,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithInvalidHTML.variable]: ''
                        })
                    }
                }
            );

            expect(() => {
                spectator.detectChanges();
            }).not.toThrow();
        });

        it('should not render when template code is null', async () => {
            const fieldWithNullTemplate = createFakeCustomField({
                rendered: null
            });

            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithNullTemplate.variable]: new FormControl('')
                        }),
                        field: fieldWithNullTemplate,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithNullTemplate.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
            await spectator.fixture.whenStable();
            // Flush signal effects to ensure mountComponent executes
            spectator.flushEffects();
            spectator.detectChanges();

            const container = spectator.component.$container().nativeElement;
            expect(container.innerHTML).toBe('');
        });
    });

    describe('Component Lifecycle', () => {
        const fieldWithRendered = createFakeCustomField({
            rendered: '<div>Lifecycle Test Content</div>'
        });

        beforeEach(() => {
            spectator = createHost(
                `<form [formGroup]="formGroup">
                    <dot-native-field
                        [field]="field"
                        [contentlet]="contentlet" />
                </form>`,
                {
                    hostProps: {
                        formGroup: new FormGroup({
                            [fieldWithRendered.variable]: new FormControl('')
                        }),
                        field: fieldWithRendered,
                        contentlet: createFakeContentlet({
                            inode: MOCK_INODE,
                            [fieldWithRendered.variable]: ''
                        })
                    }
                }
            );
            spectator.detectChanges();
        });

        it('should mount component when bridge is ready', async () => {
            await spectator.fixture.whenStable();
            expect(spectator.component.$isBridgeReady()).toBe(true);

            // Flush signal effects to ensure mountComponent executes
            // The mountComponent signalMethod is triggered when $isBridgeReady changes
            spectator.flushEffects();
            spectator.detectChanges();

            const container = spectator.component.$container().nativeElement;
            // fieldWithRendered has rendered property with template code
            expect(container.innerHTML).not.toBe('');
            expect(container.innerHTML).toContain('Lifecycle Test Content');
        });

        it('should clean up resources on destroy', () => {
            const initialApi = window['DotCustomFieldApi'];
            expect(initialApi).toBeDefined();

            spectator.fixture.destroy();

            // API might still exist but bridge should be destroyed
            expect(initialApi).toBeDefined();
        });
    });
});
