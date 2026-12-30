import { SpectatorHost, byTestId, createHostFactory, mockProvider } from '@openng/spectator/vitest';
import { MockComponent, MockModule } from 'ng-mocks';
import { of, Subject } from 'rxjs';
import { Mock, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { By } from '@angular/platform-browser';

import { BlockEditorModule } from '@dotcms/block-editor';
import { DotPropertiesService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { DotCMSEditorComponent } from '@dotcms/new-block-editor';
import { createFakeContentlet } from '@dotcms/utils-testing';

import { DotEditContentBlockEditorComponent } from './dot-edit-content-block-editor.component';

import { EDIT_CONTENT_HOST } from '../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../store/edit-content.store';
import { expectFieldLoading } from '../shared/testing/field-loading.testing';

@Component({
    standalone: false,
    selector: 'dot-custom-host',
    template: ''
})
export class MockFormComponent {
    // Host Props
    formGroup: FormGroup;
    field: DotCMSContentTypeField;
    contentlet: DotCMSContentlet;
}

const BLOCK_EDITOR_FIELD_MOCK: DotCMSContentTypeField = {
    clazz: 'com.dotcms.contenttype.model.field.ImmutableStoryBlockField',
    contentTypeId: 'test-content-type',
    dataType: 'LONG_TEXT',
    defaultValue: '',
    fieldType: 'STORY_BLOCK',
    fieldTypeLabel: 'Story Block',
    fieldVariables: [],
    fixed: false,
    hint: '',
    iDate: Date.now(),
    id: 'test-field-id',
    indexed: false,
    listed: false,
    modDate: Date.now(),
    name: 'Story Block Field',
    readOnly: false,
    required: false,
    searchable: false,
    sortOrder: 1,
    unique: false,
    variable: 'storyBlock'
};

/** Whether the editor holds a translation copied from another language, not saved yet. */
const isCopyingLocale = signal(false);

describe('DotEditContentBlockEditorComponent', () => {
    let spectator: SpectatorHost<DotEditContentBlockEditorComponent, MockFormComponent>;

    const createHost = createHostFactory({
        component: DotEditContentBlockEditorComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        overrideComponents: [
            [
                DotEditContentBlockEditorComponent,
                {
                    remove: { imports: [DotCMSEditorComponent] },
                    add: { imports: [MockComponent(DotCMSEditorComponent)] }
                }
            ]
        ],
        providers: [
            {
                provide: DotEditContentStore,
                useValue: {
                    setFieldLoading: vi.fn(),
                    hasAttemptedSubmit: signal(false),
                    currentLocale: signal({ id: 2, language: 'Spanish', country: 'Spain' }),
                    isCopyingLocale
                }
            },
            mockProvider(DotPropertiesService, {
                getFeatureFlag: vi.fn().mockReturnValue(of(true))
            }),
            // The real DotMessageService reaches for /api/v2/languages/default/keys as
            // soon as something injects it, and in jsdom that XHR fails with status 0.
            // The testing backend parks the request instead: nothing asserts on it, it
            // just must not become an unhandled HttpErrorResponse (five of them here).
            provideHttpClient(),
            provideHttpClientTesting(),
            { provide: EDIT_CONTENT_HOST, useValue: { openContent: vi.fn() } }
        ],
        detectChanges: false
    });

    beforeEach(() => {
        isCopyingLocale.set(false);
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-block-editor [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [BLOCK_EDITOR_FIELD_MOCK.variable]: new FormControl('')
                    }),
                    field: BLOCK_EDITOR_FIELD_MOCK,
                    contentlet: createFakeContentlet({
                        [BLOCK_EDITOR_FIELD_MOCK.variable]: ''
                    })
                },
                providers: [
                    {
                        provide: DotEditContentStore,
                        useValue: {
                            setFieldLoading: vi.fn(),
                            hasAttemptedSubmit: signal(false),
                            currentLocale: signal({ id: 2, language: 'Spanish', country: 'Spain' }),
                            isCopyingLocale
                        }
                    }
                ]
            }
        );
    });

    it('should pass the correct languageId to dot-block-editor', () => {
        spectator.detectChanges();

        const blockEditorElement = spectator.query('dot-block-editor');
        expect(blockEditorElement).toBeTruthy();

        // Access the component instance to verify the languageId property
        const blockEditorDebugElement = spectator.debugElement.query(By.css('dot-block-editor'));
        const blockEditorComponent = blockEditorDebugElement?.componentInstance as Record<
            string,
            unknown
        >;
        expect(blockEditorComponent.languageId).toBe(2);
    });

    it('should pass the correct field to dot-block-editor', () => {
        spectator.detectChanges();

        const blockEditorDebugElement = spectator.debugElement.query(By.css('dot-block-editor'));
        const blockEditorComponent = blockEditorDebugElement?.componentInstance as Record<
            string,
            unknown
        >;
        expect(blockEditorComponent.field).toEqual(BLOCK_EDITOR_FIELD_MOCK);
    });

    it('should pass the correct contentlet to dot-block-editor', () => {
        spectator.detectChanges();

        const blockEditorDebugElement = spectator.debugElement.query(By.css('dot-block-editor'));
        const blockEditorComponent = blockEditorDebugElement?.componentInstance as Record<
            string,
            unknown
        >;
        const contentlet = blockEditorComponent.contentlet as DotCMSContentlet;
        expect(contentlet).toBeTruthy();
        expect(contentlet[BLOCK_EDITOR_FIELD_MOCK.variable]).toBe('');
    });

    it('should give the editor the open language when a translation still holds the source contentlet', () => {
        isCopyingLocale.set(true);
        spectator.setHostInput('contentlet', createFakeContentlet({ languageId: 1 }));
        spectator.detectChanges();

        const blockEditorDebugElement = spectator.debugElement.query(By.css('dot-block-editor'));
        const blockEditorComponent = blockEditorDebugElement?.componentInstance as Record<
            string,
            unknown
        >;
        expect((blockEditorComponent['contentlet'] as DotCMSContentlet).languageId).toBe(2);
    });

    it('should pass hasFieldError to dot-block-editor', () => {
        spectator.detectChanges();

        const blockEditorDebugElement = spectator.debugElement.query(By.css('dot-block-editor'));
        const blockEditorComponent = blockEditorDebugElement?.componentInstance as Record<
            string,
            unknown
        >;
        // Initially should be false (no errors)
        expect(blockEditorComponent.hasError).toBe(false);
    });

    it('should use formControlName from field variable', () => {
        spectator.detectChanges();

        const blockEditorElement = spectator.query('dot-block-editor');
        expect(blockEditorElement).toBeTruthy();

        const formGroup = spectator.hostComponent.formGroup;
        expect(formGroup.get(BLOCK_EDITOR_FIELD_MOCK.variable)).toBeTruthy();
    });
});

/**
 * T-02 — the required asterisk on a Block Editor (AC-108).
 *
 * This field is the trap the whole `dotFieldRequired` decision turns on. Every other required
 * field carries `Validators.required`, so the directive's `checkIsRequiredControl` mode would
 * find it. A required Block Editor does NOT: `getFieldValidators` pushes
 * `blockEditorRequiredValidator()` instead (dot-edit-content-form.component.ts:773), so that mode
 * reads no `Validators.required`, removes the class, and the asterisk silently disappears.
 *
 * The source of truth is the content type's `field.required`, surfaced by BaseWrapperField's
 * `isRequired` getter. Hence BARE mode. This test is what stops a future refactor from "tidying"
 * the directive into checkIsRequiredControl.
 */
describe('DotEditContentBlockEditorComponent — required indicator', () => {
    let spectator: SpectatorHost<DotEditContentBlockEditorComponent, MockFormComponent>;

    const createHost = createHostFactory({
        component: DotEditContentBlockEditorComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        overrideComponents: [
            [
                DotEditContentBlockEditorComponent,
                {
                    remove: { imports: [DotCMSEditorComponent] },
                    add: { imports: [MockComponent(DotCMSEditorComponent)] }
                }
            ]
        ],
        providers: [
            {
                provide: DotEditContentStore,
                useValue: {
                    setFieldLoading: vi.fn(),
                    hasAttemptedSubmit: signal(false),
                    currentLocale: signal({ id: 2, language: 'Spanish', country: 'Spain' }),
                    isCopyingLocale
                }
            },
            mockProvider(DotPropertiesService, {
                getFeatureFlag: vi.fn().mockReturnValue(of(true))
            }),
            provideHttpClient(),
            provideHttpClientTesting(),
            { provide: EDIT_CONTENT_HOST, useValue: { openContent: vi.fn() } }
        ],
        detectChanges: false
    });

    const renderWith = (field: DotCMSContentTypeField) => {
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-block-editor [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({ [field.variable]: new FormControl('') }),
                    field,
                    contentlet: createFakeContentlet({ [field.variable]: '' })
                }
            }
        );
        spectator.detectChanges();
    };

    it('should render the asterisk when the content type marks the field required', () => {
        renderWith({ ...BLOCK_EDITOR_FIELD_MOCK, required: true });

        const label = spectator.query('label');

        expect(label).toBeTruthy();
        expect(label?.classList.contains('p-label-input-required')).toBe(true);
    });

    it('should NOT render the asterisk when the field is not required', () => {
        renderWith({ ...BLOCK_EDITOR_FIELD_MOCK, required: false });

        const label = spectator.query('label');

        expect(label).toBeTruthy();
        expect(label?.classList.contains('p-label-input-required')).toBe(false);
    });

    /**
     * T-09 / AC-204 — the hint is plain text below the control, never a tooltip.
     *
     * Block Editor is the LAST caller of `dot-card-field-label`'s `hint` input, which rendered a
     * `pi pi-info-circle` next to the label and put the text behind a hover. A hint that has to be
     * discovered is not a hint.
     */
    it('should render the hint as text below the control, not as a tooltip icon', () => {
        renderWith({ ...BLOCK_EDITOR_FIELD_MOCK, hint: 'Tell the story, not the summary' });

        expect(spectator.query('i.pi-info-circle')).toBeNull();
        expect(spectator.query('.p-field-hint')?.textContent.trim()).toBe(
            'Tell the story, not the summary'
        );
    });

    it('should render no hint element at all when the field has no hint (AC-205)', () => {
        renderWith({ ...BLOCK_EDITOR_FIELD_MOCK, hint: '' });

        expect(spectator.query('.p-field-hint')).toBeNull();
    });
});

/**
 * A block editor asks to edit a contentlet embedded in the document (#38303, R8). Neither editor
 * navigates the window any more: they emit `contentletEdit`, and the field asks the form's host to
 * open that content, which stacks a panel.
 */
describe('DotEditContentBlockEditorComponent — opening embedded content', () => {
    let spectator: SpectatorHost<DotEditContentBlockEditorComponent, MockFormComponent>;
    let host: { openContent: Mock };

    const createHost = createHostFactory({
        component: DotEditContentBlockEditorComponent,
        host: MockFormComponent,
        imports: [ReactiveFormsModule],
        overrideComponents: [
            [
                DotEditContentBlockEditorComponent,
                {
                    remove: { imports: [DotCMSEditorComponent, BlockEditorModule] },
                    add: {
                        imports: [
                            MockComponent(DotCMSEditorComponent),
                            MockModule(BlockEditorModule)
                        ]
                    }
                }
            ]
        ],
        providers: [
            {
                provide: DotEditContentStore,
                useValue: {
                    setFieldLoading: vi.fn(),
                    hasAttemptedSubmit: signal(false),
                    currentLocale: signal({ id: 2, language: 'Spanish', country: 'Spain' }),
                    isCopyingLocale
                }
            },
            { provide: EDIT_CONTENT_HOST, useFactory: () => host },
            provideHttpClient(),
            provideHttpClientTesting()
        ],
        detectChanges: false
    });

    /**
     * Renders the field with the new editor (`dot-block-editor`) or the old one
     * (`dot-old-block-editor`), as `FEATURE_FLAG_NEW_BLOCK_EDITOR` decides.
     */
    const renderWith = (newEditor: boolean | Subject<boolean>, controlDisabled = false) => {
        host = { openContent: vi.fn() };
        spectator = createHost(
            `<form [formGroup]="formGroup">
                <dot-edit-content-block-editor [field]="field" [contentlet]="contentlet" />
            </form>`,
            {
                hostProps: {
                    formGroup: new FormGroup({
                        [BLOCK_EDITOR_FIELD_MOCK.variable]: new FormControl({
                            value: '',
                            disabled: controlDisabled
                        })
                    }),
                    field: BLOCK_EDITOR_FIELD_MOCK,
                    contentlet: createFakeContentlet({ [BLOCK_EDITOR_FIELD_MOCK.variable]: '' })
                },
                providers: [
                    mockProvider(DotPropertiesService, {
                        getFeatureFlag: vi
                            .fn()
                            .mockReturnValue(
                                typeof newEditor === 'boolean' ? of(newEditor) : newEditor
                            )
                    })
                ]
            }
        );
        spectator.detectChanges();
    };

    // The new editor emits the whole embedded contentlet; the old one only what it needs.
    it.each([
        [
            'the new block editor',
            true,
            'dot-block-editor',
            {
                identifier: 'embedded-id',
                inode: 'embedded-inode',
                contentType: 'Blog',
                title: 'Embedded blog'
            }
        ],
        [
            'the old block editor',
            false,
            'dot-old-block-editor',
            { inode: 'embedded-inode', contentType: 'Blog' }
        ]
    ])(
        'should ask the host to open the contentlet %s names, for editing',
        (_editor, newEditor, selector, emitted) => {
            renderWith(newEditor);
            const editor = spectator.debugElement.query(By.css(selector));

            expect(editor, `${selector} renders`).toBeTruthy();
            editor.triggerEventHandler('contentletEdit', emitted);

            expect(host.openContent).toHaveBeenCalledWith({
                request: { mode: 'edit', inode: 'embedded-inode', contentType: 'Blog' },
                source: 'block-editor'
            });
        }
    );

    describe('loading state', () => {
        let flag$: Subject<boolean>;

        const render = (controlDisabled = false) => {
            flag$ = new Subject<boolean>();
            renderWith(flag$, controlDisabled);
        };

        const answer = (value: boolean) => {
            flag$.next(value);
            spectator.detectChanges();
        };

        /** The Block Editor's loading state: its editor, inert under the glass overlay. */
        const GLASS = { overlay: true, inert: 'block-editor-content' } as const;

        it('should render the new editor, inert, enabled and busy while the flag is pending', () => {
            render();
            const control = spectator.hostComponent.formGroup.get(BLOCK_EDITOR_FIELD_MOCK.variable);

            expect(spectator.query('dot-block-editor')).toBeTruthy();
            expect(spectator.query('dot-old-block-editor')).toBeNull();
            expectFieldLoading(spectator, { ...GLASS, busy: true });
            // The glass and `inert` are the whole treatment: loading never disables the control,
            // which would dim the editor and drop its value from the form's value.
            expect(control?.enabled).toBe(true);
        });

        // AC3: nothing the editor asks for opens while it loads, and the same request opens once
        // it has loaded.
        it('should not open embedded content while the flag is pending, and open it once ready', () => {
            render();
            const edit = { inode: 'embedded-inode', contentType: 'Blog' };

            spectator.debugElement
                .query(By.css('dot-block-editor'))
                .triggerEventHandler('contentletEdit', edit);

            expect(host.openContent).not.toHaveBeenCalled();

            answer(true);
            spectator.debugElement
                .query(By.css('dot-block-editor'))
                .triggerEventHandler('contentletEdit', edit);

            expect(host.openContent).toHaveBeenCalledTimes(1);
        });

        it('should keep the same editor and drop the overlay when the flag answers true', () => {
            render();
            const editor = spectator.query('dot-block-editor');

            answer(true);

            expect(spectator.query('dot-block-editor')).toBe(editor);
            expectFieldLoading(spectator, { ...GLASS, busy: false });
        });

        it('should swap in the legacy editor when the flag answers false', () => {
            render();

            answer(false);

            expect(spectator.query('dot-block-editor')).toBeNull();
            expect(spectator.query('dot-old-block-editor')).toBeTruthy();
            expect(spectator.query(byTestId('field-loading-overlay'))).toBeNull();
        });

        // #38884 AC7: the author is never blocked, and is told which editor they got.
        it('should leave the loading state, with the new editor and a message, when the flag request fails', () => {
            render();
            expect(spectator.query(byTestId('field-load-error'))).toBeNull();

            flag$.error(new Error('boom'));
            spectator.detectChanges();

            expect(spectator.query('dot-block-editor')).toBeTruthy();
            expectFieldLoading(spectator, { ...GLASS, busy: false });
            expect(spectator.query(byTestId('field-load-error'))).toHaveText(
                'dot.edit.content.field.loading.block-editor.error'
            );
        });

        it('should show no message when the flag answers', () => {
            render();

            answer(true);

            expect(spectator.query(byTestId('field-load-error'))).toBeNull();
        });

        it('should look like today when ready and the form is disabled', () => {
            render(true);
            answer(true);

            expectFieldLoading(spectator, { ...GLASS, busy: false });
            expect(spectator.query('dot-block-editor')).toBeTruthy();
        });
    });
});
