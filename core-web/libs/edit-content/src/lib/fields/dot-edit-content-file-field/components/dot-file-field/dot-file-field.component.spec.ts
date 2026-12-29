import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of, Subject } from 'rxjs';
import { Mock, vi } from 'vitest';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';

import { DialogService } from 'primeng/dynamicdialog';

import {
    DotAiConfigService,
    DotMessageService,
    DotSiteService,
    DotWorkflowActionsFireService
} from '@dotcms/data-access';
import {
    DotCMSContentlet,
    DotGeneratedAIImage,
    DotLanguage,
    DotSite,
    PromptType
} from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import {
    ASSET_PICKER_LAUNCHER,
    AngularAssetPickerLauncher,
    DotAssetPickerComponent
} from '@dotcms/ui';
import { createFakeContentlet } from '@dotcms/utils-testing';

import { DotFileFieldComponent } from './dot-file-field.component';

import { DotEditContentStore } from '../../../../store/edit-content.store';
import { BINARY_FIELD_MOCK, FILE_FIELD_MOCK, IMAGE_FIELD_MOCK } from '../../../../utils/mocks';
import { IMAGE_EDITOR_LAUNCHER } from '../../../shared/image-editor-launcher';
import { expectFieldLoading } from '../../../shared/testing/field-loading.testing';
import {
    LegacyDialogImageEditorLauncher,
    LegacyDojoImageEditorLauncher
} from '../../services/image-editor';
import { DotFileFieldUploadService } from '../../services/upload-file/upload-file.service';
import { FileFieldStore } from '../../store/file-field.store';
import { DotFileFieldPreviewComponent } from '../dot-file-field-preview/dot-file-field-preview.component';
import { DotFileFieldUiMessageComponent } from '../dot-file-field-ui-message/dot-file-field-ui-message.component';
import { DotFormFileEditorComponent } from '../dot-form-file-editor/dot-form-file-editor.component';

/** The AssetPicker needs a site to browse; GlobalStore supplies it. */
const SITE_MOCK: DotSite = {
    identifier: 'site-1',
    hostname: 'demo.dotcms.com',
    aliases: null,
    archived: false
};

describe('DotFileFieldComponent', () => {
    let spectator: Spectator<DotFileFieldComponent>;

    // Shared mock for the new Angular image editor launcher. Configured per-test
    // (provided at factory level so it survives component re-creation without
    // triggering a post-instantiation `overrideProvider`).
    const mockImageEditorLauncher = {
        isAvailable: vi.fn().mockReturnValue(false),
        open: vi.fn().mockReturnValue(of(null))
    };

    /** The language open in the editor. `undefined` while the locales load. */
    const currentLocale = signal<DotLanguage | undefined>(undefined);
    /** Whether the editor holds a translation copied from another language, not saved yet. */
    const isCopyingLocale = signal(false);

    const createComponent = createComponentFactory({
        component: DotFileFieldComponent,
        imports: [ReactiveFormsModule],
        componentMocks: [DotFileFieldPreviewComponent, DotFileFieldUiMessageComponent],
        providers: [
            mockProvider(GlobalStore, { siteDetails: signal(SITE_MOCK) }),
            FileFieldStore,
            mockProvider(DotFileFieldUploadService),
            mockProvider(DotEditContentStore, {
                currentLocale,
                isCopyingLocale,
                hasAttemptedSubmit: signal(false)
            }),
            mockProvider(DialogService),
            mockProvider(DotSiteService, { getCurrentSite: vi.fn(() => of(SITE_MOCK)) }),
            // Angular Edit Content host: the launcher is what makes the new AssetPicker the
            // picker here. The legacy-host branch lives in
            // `dot-file-field.component.legacy-picker.spec.ts`.
            { provide: ASSET_PICKER_LAUNCHER, useClass: AngularAssetPickerLauncher },
            LegacyDialogImageEditorLauncher,
            LegacyDojoImageEditorLauncher,
            mockProvider(DotWorkflowActionsFireService),
            { provide: IMAGE_EDITOR_LAUNCHER, useValue: mockImageEditorLauncher },
            mockProvider(DotMessageService, {
                get: vi.fn().mockReturnValue('Test Message')
            }),
            mockProvider(DotAiConfigService, {
                checkPluginInstallation: vi.fn().mockReturnValue(of(false))
            }),
            provideHttpClient(),
            provideHttpClientTesting()
        ]
    });

    beforeEach(() => {
        mockImageEditorLauncher.isAvailable.mockReset().mockReturnValue(false);
        mockImageEditorLauncher.open.mockReset().mockReturnValue(of(null));
        currentLocale.set(undefined);
        isCopyingLocale.set(false);

        spectator = createComponent({
            props: {
                field: IMAGE_FIELD_MOCK,
                contentlet: createFakeContentlet({ [IMAGE_FIELD_MOCK.variable]: null }),
                hasError: false
            } as never
        });
    });

    describe('AI image generation', () => {
        const AI_CONTENTLET = createFakeContentlet({
            identifier: 'ai-contentlet-identifier',
            inode: 'ai-contentlet-inode',
            folder: 'SYSTEM_FOLDER',
            asset: '/dA/ai-contentlet-inode/asset/generated.png',
            assetMetaData: {
                contentType: 'image/png',
                isImage: true,
                length: 12345,
                name: 'generated.png'
            }
        });

        const AI_IMAGE: DotGeneratedAIImage = {
            request: { text: 'a cat', type: PromptType.INPUT, size: '1024x1024' },
            response: {
                originalPrompt: 'a cat',
                response: 'temp_ai_file_id',
                revised_prompt: 'a cat revised',
                tempFileName: 'generated.png',
                url: '/dA/ai-contentlet-inode/asset/generated.png',
                contentlet: AI_CONTENTLET
            }
        };

        const setupWithField = (field: typeof BINARY_FIELD_MOCK | typeof IMAGE_FIELD_MOCK) => {
            spectator = createComponent({
                props: {
                    field,
                    contentlet: createFakeContentlet({ [field.variable]: null }),
                    hasError: false
                } as never
            });

            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockReturnValue({
                onClose: of(AI_IMAGE),
                close: vi.fn()
            });

            spectator.detectChanges();

            return dialogService;
        };

        /**
         * AC-209 — this widget has no control a label can reach: the file input is display:none,
         * and what is left are a dropzone and buttons. The widget names itself instead.
         *
         * `labelledBy` is an input rather than a value derived here, because this component also
         * compiles into the dotcms-binary-field-builder bundle the legacy Dojo editor loads, where
         * no such label exists. Left empty there, the attribute is simply absent rather than
         * pointing at an id that is not on the page.
         */
        it('should expose itself as a group, named only when a label id is supplied', () => {
            spectator.detectChanges();

            expect(spectator.element.getAttribute('role')).toBe('group');
            expect(spectator.element.getAttribute('aria-labelledby')).toBeNull();

            spectator.setInput('labelledBy', 'label-' + IMAGE_FIELD_MOCK.variable);
            spectator.detectChanges();

            expect(spectator.element.getAttribute('aria-labelledby')).toBe(
                'label-' + IMAGE_FIELD_MOCK.variable
            );
        });

        it('should store the AI image as a temp file for Binary fields', () => {
            setupWithField(BINARY_FIELD_MOCK);

            const setPreviewFileSpy = vi.spyOn(spectator.component.store, 'setPreviewFile');

            spectator.component.showAIImagePromptDialog();

            expect(setPreviewFileSpy).toHaveBeenCalledWith({
                source: 'temp',
                file: expect.objectContaining({
                    id: 'temp_ai_file_id',
                    fileName: 'generated.png',
                    referenceUrl: '/dA/ai-contentlet-inode/asset/generated.png'
                })
            });
            // The binary field value must be the temp id, not the contentlet identifier.
            expect(spectator.component.store.value()).toBe('temp_ai_file_id');
        });

        it('should store the AI image as a contentlet for Image fields', () => {
            setupWithField(IMAGE_FIELD_MOCK);

            const setPreviewFileSpy = vi.spyOn(spectator.component.store, 'setPreviewFile');

            spectator.component.showAIImagePromptDialog();

            expect(setPreviewFileSpy).toHaveBeenCalledWith({
                source: 'contentlet',
                file: AI_CONTENTLET
            });
            expect(spectator.component.store.value()).toBe('ai-contentlet-identifier');
        });
    });

    describe('image editor', () => {
        const EDITED_TEMP_FILE = { id: 'edited-temp-id', fileName: 'edited.png' };

        // Puts an image temp file in preview so `$canEditImage()` is true (Binary + isImage).
        const setupBinaryWithImage = () => {
            spectator = createComponent({
                props: {
                    field: BINARY_FIELD_MOCK,
                    contentlet: createFakeContentlet({ [BINARY_FIELD_MOCK.variable]: null }),
                    hasError: false
                } as never
            });
            spectator.detectChanges();

            spectator.component.store.setPreviewFile({
                source: 'temp',
                file: {
                    id: 'temp-1',
                    fileName: 'img.png',
                    metadata: { isImage: true, contentType: 'image/png', name: 'img.png' }
                }
            } as never);
            spectator.detectChanges();
        };

        it('should edit the clicked binary field, not the title image, when the parent has two image fields', () => {
            mockImageEditorLauncher.isAvailable.mockReturnValue(true);

            // Saved item with two image binaries. `imageOne` is the title image and carries
            // its own focal point; the field under test (`binaryField`) carries another one.
            const parent = createFakeContentlet({
                inode: 'parent-inode',
                titleImage: 'imageOne',
                imageOne: 'one.png',
                imageOneMetaData: {
                    isImage: true,
                    contentType: 'image/png',
                    name: 'one.png',
                    focalPoint: '0.2,0.3'
                },
                [BINARY_FIELD_MOCK.variable]: 'two.png',
                [`${BINARY_FIELD_MOCK.variable}MetaData`]: {
                    isImage: true,
                    contentType: 'image/png',
                    name: 'two.png',
                    focalPoint: '0.7,0.8'
                }
            });

            spectator = createComponent({
                props: { field: BINARY_FIELD_MOCK, contentlet: parent, hasError: false } as never
            });
            // ngAfterViewInit hydrates the preview from the parent contentlet
            // (FileFieldStore.setFileFromContentlet) tagged with the field it belongs to.
            spectator.detectChanges();
            vi.spyOn(spectator.component.store, 'applyEditedImage').mockImplementation(
                () => undefined
            );

            spectator.component.onEditImage();

            expect(mockImageEditorLauncher.open).toHaveBeenCalledWith(
                expect.objectContaining({
                    inode: 'parent-inode',
                    variable: BINARY_FIELD_MOCK.variable,
                    fieldName: BINARY_FIELD_MOCK.variable,
                    focalPoint: { x: 0.7, y: 0.8 }
                })
            );
        });

        it('should keep editing a standalone dotAsset through its own titleImage field', () => {
            mockImageEditorLauncher.isAvailable.mockReturnValue(true);
            setupBinaryWithImage();

            // "Select existing file" / AI image: the previewed contentlet is the dotAsset
            // itself, whose binary lives in the field named by its `titleImage`.
            spectator.component.store.setPreviewFile({
                source: 'contentlet',
                file: {
                    ...createFakeContentlet({}),
                    inode: 'asset-inode',
                    titleImage: 'asset',
                    assetMetaData: {
                        isImage: true,
                        contentType: 'image/png',
                        name: 'asset.png',
                        focalPoint: '0.4,0.6'
                    }
                }
            } as never);
            spectator.detectChanges();
            vi.spyOn(spectator.component.store, 'applyEditedImage').mockImplementation(
                () => undefined
            );

            spectator.component.onEditImage();

            expect(mockImageEditorLauncher.open).toHaveBeenCalledWith(
                expect.objectContaining({
                    inode: 'asset-inode',
                    variable: 'asset',
                    fieldName: 'asset',
                    focalPoint: { x: 0.4, y: 0.6 }
                })
            );
        });

        it('should open the new Angular editor when its launcher is available', () => {
            mockImageEditorLauncher.isAvailable.mockReturnValue(true);
            mockImageEditorLauncher.open.mockReturnValue(of(EDITED_TEMP_FILE));
            setupBinaryWithImage();

            const applySpy = vi
                .spyOn(spectator.component.store, 'applyEditedImage')
                .mockImplementation(() => undefined);

            spectator.component.onEditImage();

            expect(mockImageEditorLauncher.open).toHaveBeenCalledWith(
                expect.objectContaining({
                    tempId: 'temp-1',
                    variable: BINARY_FIELD_MOCK.variable,
                    fieldName: BINARY_FIELD_MOCK.variable,
                    mimeType: 'image/png'
                })
            );
            expect(applySpy).toHaveBeenCalled();
        });

        it('should fall back to the legacy editor when the new launcher is unavailable', () => {
            mockImageEditorLauncher.isAvailable.mockReturnValue(false);
            setupBinaryWithImage();

            const legacy = spectator.fixture.debugElement.injector.get(
                LegacyDialogImageEditorLauncher
            );
            const legacyOpenSpy = vi
                .spyOn(legacy, 'open')
                .mockReturnValue(of(EDITED_TEMP_FILE) as never);
            const applySpy = vi
                .spyOn(spectator.component.store, 'applyEditedImage')
                .mockImplementation(() => undefined);

            spectator.component.onEditImage();

            expect(mockImageEditorLauncher.open).not.toHaveBeenCalled();
            expect(legacyOpenSpy).toHaveBeenCalled();
            expect(applySpy).toHaveBeenCalled();
        });

        it('should route SVG contentlets to the source-code editor with the fetched text', () => {
            mockImageEditorLauncher.isAvailable.mockReturnValue(true);
            setupBinaryWithImage();

            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockReturnValue({
                onClose: of(null),
                close: vi.fn()
            });

            spectator.component.store.setPreviewFile({
                source: 'contentlet',
                file: {
                    ...createFakeContentlet({}),
                    inode: 'svg-inode',
                    fileAssetVersion: '/dA/svg-inode/fileAsset/test.svg',
                    metaData: { isImage: true, contentType: 'image/svg+xml', name: 'test.svg' }
                }
            } as never);
            spectator.detectChanges();

            spectator.component.onEditImage();

            const httpTesting = spectator.inject(HttpTestingController);
            httpTesting.expectOne('/dA/svg-inode/fileAsset/test.svg').flush('<svg>source</svg>');

            expect(mockImageEditorLauncher.open).not.toHaveBeenCalled();
            expect(dialogService.open).toHaveBeenCalledWith(
                DotFormFileEditorComponent,
                expect.objectContaining({
                    data: expect.objectContaining({
                        uploadedFile: expect.objectContaining({
                            file: expect.objectContaining({ content: '<svg>source</svg>' })
                        })
                    })
                })
            );
        });

        it('should route temp SVGs to the source-code editor using the reference URL', () => {
            mockImageEditorLauncher.isAvailable.mockReturnValue(true);
            setupBinaryWithImage();

            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockReturnValue({
                onClose: of(null),
                close: vi.fn()
            });

            spectator.component.store.setPreviewFile({
                source: 'temp',
                file: {
                    id: 'temp-svg',
                    fileName: 'test.svg',
                    referenceUrl: '/dA/temp-svg/tmp/test.svg',
                    metadata: { isImage: true, contentType: 'image/svg+xml', name: 'test.svg' }
                }
            } as never);
            spectator.detectChanges();

            spectator.component.onEditImage();

            const httpTesting = spectator.inject(HttpTestingController);
            httpTesting.expectOne('/dA/temp-svg/tmp/test.svg').flush('<svg>temp</svg>');

            expect(mockImageEditorLauncher.open).not.toHaveBeenCalled();
            expect(dialogService.open).toHaveBeenCalledWith(
                DotFormFileEditorComponent,
                expect.objectContaining({
                    data: expect.objectContaining({
                        uploadedFile: expect.objectContaining({
                            file: expect.objectContaining({ content: '<svg>temp</svg>' })
                        })
                    })
                })
            );
        });
    });

    describe('edit image availability', () => {
        const IMAGE_ASSET_META = { isImage: true, contentType: 'image/png', name: 'beach.png' };
        const NON_IMAGE_ASSET_META = {
            isImage: false,
            contentType: 'application/pdf',
            name: 'doc.pdf'
        };

        // Hydrates the preview from a referenced dotAsset contentlet (Image/File
        // fields), whose metadata lives in `assetMetaData`.
        const setReferencedAsset = (
            field: typeof IMAGE_FIELD_MOCK,
            assetMetaData: Record<string, unknown>
        ) => {
            spectator = createComponent({
                props: {
                    field,
                    contentlet: createFakeContentlet({ [field.variable]: 'ref-identifier' }),
                    hasError: false
                } as never
            });
            spectator.detectChanges();

            spectator.component.store.setPreviewFile({
                source: 'contentlet',
                file: { identifier: 'ref-identifier', inode: 'ref-inode', assetMetaData } as never
            });
            spectator.detectChanges();
        };

        it('shows the editor for an Image field pointing at an image asset', () => {
            setReferencedAsset(IMAGE_FIELD_MOCK, IMAGE_ASSET_META);
            expect(spectator.component.$canEditImage()).toBe(true);
        });

        it('shows the editor for a File field when the referenced asset is an image', () => {
            setReferencedAsset(FILE_FIELD_MOCK, IMAGE_ASSET_META);
            expect(spectator.component.$canEditImage()).toBe(true);
        });

        it('hides the editor for a File field when the referenced asset is not an image', () => {
            setReferencedAsset(FILE_FIELD_MOCK, NON_IMAGE_ASSET_META);
            expect(spectator.component.$canEditImage()).toBe(false);
        });

        it('hides the editor for an empty Image field', () => {
            spectator = createComponent({
                props: {
                    field: IMAGE_FIELD_MOCK,
                    contentlet: createFakeContentlet({ [IMAGE_FIELD_MOCK.variable]: null }),
                    hasError: false
                } as never
            });
            spectator.detectChanges();
            expect(spectator.component.$canEditImage()).toBe(false);
        });

        it('keeps Binary hidden for a non-image file', () => {
            spectator = createComponent({
                props: {
                    field: BINARY_FIELD_MOCK,
                    contentlet: createFakeContentlet({ [BINARY_FIELD_MOCK.variable]: null }),
                    hasError: false
                } as never
            });
            spectator.detectChanges();
            spectator.component.store.setPreviewFile({
                source: 'temp',
                file: {
                    id: 'temp-1',
                    fileName: 'doc.pdf',
                    metadata: { isImage: false, contentType: 'application/pdf', name: 'doc.pdf' }
                }
            } as never);
            spectator.detectChanges();
            expect(spectator.component.$canEditImage()).toBe(false);
        });
    });

    describe('select existing file (Angular host)', () => {
        /** Stubs `DialogService.open` so the picker can be opened and inspected. */
        const stubDialog = () => {
            const dialogService = spectator.inject(DialogService);
            (dialogService.open as Mock).mockReturnValue({
                onClose: of(null),
                close: vi.fn()
            });

            return dialogService;
        };

        it('should open the new AssetPicker', () => {
            const dialogService = stubDialog();

            spectator.component.showSelectExistingFileDialog();

            expect((dialogService.open as Mock).mock.calls[0][0]).toBe(DotAssetPickerComponent);
        });

        it('should scope the picker to the field it was opened from', () => {
            const dialogService = stubDialog();

            spectator.component.showSelectExistingFileDialog();

            // IMAGE_FIELD_MOCK is the mounted field, so the picker narrows to images silently.
            expect((dialogService.open as Mock).mock.calls[0][1].data).toEqual(
                expect.objectContaining({ site: SITE_MOCK, mimeTypes: ['image/*'] })
            );
        });

        it('should use the new language while a translation still holds the source contentlet', () => {
            const dialogService = stubDialog();
            spectator.setInput('contentlet', createFakeContentlet({ languageId: 1 }));
            currentLocale.set({ id: 2 } as DotLanguage);
            isCopyingLocale.set(true);

            spectator.component.showSelectExistingFileDialog();

            expect((dialogService.open as Mock).mock.calls[0][1].data.languageId).toBe('2');
        });
    });

    describe('language of the stored asset', () => {
        /** Writes a stored value and returns the language its asset was asked for in. */
        const loadedLanguage = () => {
            const getAssetData = vi.spyOn(spectator.component.store, 'getAssetData');
            spectator.component.writeValue('asset-identifier');
            spectator.detectChanges();

            return (getAssetData.mock.calls[0][0] as { languageId?: string }).languageId;
        };

        it('should be the language of the content, not one the editor is leaving', () => {
            // After switching to a saved translation, its contentlet arrives before the locales.
            spectator.setInput('contentlet', createFakeContentlet({ languageId: 2 }));
            currentLocale.set({ id: 1 } as DotLanguage);

            expect(loadedLanguage()).toBe('2');
        });

        it('should be the new language in a translation copied from another one', () => {
            spectator.setInput('contentlet', createFakeContentlet({ languageId: 1 }));
            currentLocale.set({ id: 2 } as DotLanguage);
            isCopyingLocale.set(true);

            expect(loadedLanguage()).toBe('2');
        });

        it('should reload when switching to a saved translation with the same asset', () => {
            spectator.setInput('contentlet', createFakeContentlet({ languageId: 1 }));
            const getAssetData = vi.spyOn(spectator.component.store, 'getAssetData');
            spectator.component.writeValue('asset-identifier');
            spectator.detectChanges();

            // The form is reused, so the field gets the same identifier again.
            spectator.setInput('contentlet', createFakeContentlet({ languageId: 2 }));
            spectator.component.writeValue('asset-identifier');
            spectator.detectChanges();

            expect(getAssetData).toHaveBeenLastCalledWith({
                identifier: 'asset-identifier',
                languageId: '2'
            });
        });

        it('should not reload when the contentlet changes but its language does not', () => {
            spectator.setInput('contentlet', createFakeContentlet({ languageId: 1 }));
            const getAssetData = vi.spyOn(spectator.component.store, 'getAssetData');
            spectator.component.writeValue('asset-identifier');
            spectator.detectChanges();

            spectator.setInput('contentlet', createFakeContentlet({ languageId: 1, locked: true }));
            spectator.detectChanges();

            expect(getAssetData).toHaveBeenCalledTimes(1);
        });
    });

    describe('vertical layout', () => {
        it('should use horizontal layout by default', () => {
            spectator.detectChanges();
            const container = spectator.query('[data-testid="file-field-container"]');
            expect(container).toHaveClass('dot-file-field__container');
            expect(container).not.toHaveClass('dot-file-field__container--vertical');
        });

        it('should use vertical layout when vertical input is true', () => {
            spectator.setInput('vertical' as never, true);
            spectator.detectChanges();
            const container = spectator.query('[data-testid="file-field-container"]');
            expect(container).toHaveClass('dot-file-field__container--vertical');
        });
    });
    describe('Loading state', () => {
        let asset$: Subject<DotCMSContentlet>;

        const container = () => spectator.query(byTestId('file-field-container'));
        const fileInput = () => {
            const input = spectator.query<HTMLInputElement>(byTestId('file-field__file-input'));

            expect(input, 'the file input renders').toBeTruthy();

            return input as HTMLInputElement;
        };
        /** The "Import from URL" action's button. */
        const importFromUrl = () => {
            const button = spectator
                .query(byTestId('action-import-from-url'))
                ?.querySelector('button');

            expect(button, 'the Import from URL action renders').toBeTruthy();

            return button as HTMLButtonElement;
        };
        /** The widget's loading state: its own `aria-busy`, the empty state inert under glass. */
        const glass = (busy: boolean, inert = true) => ({
            busy,
            busyOn: spectator.element,
            overlay: true,
            inert: inert ? ['.dot-file-field__drop-zone', '.dot-file-field__actions'] : []
        });

        const startLoading = (field = IMAGE_FIELD_MOCK) => {
            spectator.setInput('field' as never, field);
            spectator.detectChanges();
            asset$ = new Subject<DotCMSContentlet>();
            vi.spyOn(
                spectator.inject(DotFileFieldUploadService, true),
                'getContentById'
            ).mockReturnValue(asset$);
            spectator.component.writeValue('asset-identifier');
            spectator.flushEffects();
            spectator.detectChanges();
        };

        describe('while the stored asset loads', () => {
            beforeEach(() => startLoading());

            it('should show the empty state, inert and busy, under the overlay', () => {
                expectFieldLoading(spectator, glass(true));
                expect(spectator.query(byTestId('loading'))).toBeNull();
                expect(spectator.query(byTestId('preview'))).toBeNull();
                expect(spectator.component.$isLoading()).toBe(true);
            });

            it('should not look disabled or uploading', () => {
                expect(container()).toHaveClass('dot-file-field__container--loading');
                expect(container()).not.toHaveClass('dot-file-field__container--disabled');
                expect(container()).not.toHaveClass('dot-file-field__container--uploading');
            });

            it('should say it is checking for an image, without promising one', () => {
                expect(spectator.inject(DotMessageService).get).toHaveBeenCalledWith(
                    'dot.edit.content.field.loading.image'
                );
            });

            it('should show the preview once the asset arrives', () => {
                asset$.next(createFakeContentlet({ identifier: 'asset-identifier' }));
                spectator.detectChanges();

                expectFieldLoading(spectator, glass(false, false));
                expect(spectator.query(byTestId('preview'))).toBeTruthy();
            });

            it('should leave the loading state, empty and usable, when the request fails', () => {
                asset$.error(new Error('boom'));
                spectator.detectChanges();

                expectFieldLoading(spectator, glass(false));
                expect(spectator.component.$isLoading()).toBe(false);
            });

            // AC3: the controls under the glass are inert in a browser; a click that still
            // reaches them (jsdom has no `inert`) must not start anything either.
            it('should not open the file picker or the URL import from a click', () => {
                const pickerClick = vi.spyOn(fileInput(), 'click');

                spectator.click(byTestId('choose-file-btn'));
                spectator.click(importFromUrl());

                expect(pickerClick).not.toHaveBeenCalled();
                expect(spectator.inject(DialogService).open).not.toHaveBeenCalled();
            });

            it('should open both from the same clicks once the request settles', () => {
                asset$.error(new Error('boom'));
                spectator.detectChanges();
                (spectator.inject(DialogService).open as Mock).mockReturnValue({
                    onClose: of(null),
                    close: vi.fn()
                });
                const pickerClick = vi.spyOn(fileInput(), 'click');

                spectator.click(byTestId('choose-file-btn'));
                spectator.click(importFromUrl());

                expect(pickerClick).toHaveBeenCalledTimes(1);
                expect(spectator.inject(DialogService).open).toHaveBeenCalledTimes(1);
            });
        });

        it('should say it is checking for a file on a File field', () => {
            startLoading(FILE_FIELD_MOCK);

            expect(spectator.inject(DotMessageService).get).toHaveBeenCalledWith(
                'dot.edit.content.field.loading.file'
            );
        });

        it('should not load for content without a stored file', () => {
            spectator.detectChanges();

            expectFieldLoading(spectator, glass(false));
        });

        it('should look like today when ready and the form is disabled', () => {
            spectator.detectChanges();
            spectator.component.setDisabledState(true);
            spectator.detectChanges();

            expectFieldLoading(spectator, glass(false));
            expect(container()).toHaveClass('dot-file-field__container--disabled');
            expect(container()).not.toHaveClass('dot-file-field__container--loading');
        });
    });
});
