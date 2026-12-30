import { SpyObject, mockProvider } from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';

import { DotWorkflowActionsFireService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSTempFile } from '@dotcms/dotcms-models';

import { FileFieldStore } from './file-field.store';

import { UIMessage } from '../../../models/dot-edit-content-file.model';
import { NEW_FILE_MOCK, TEMP_FILE_MOCK } from '../../../utils/mocks';
import { DotFileFieldUploadService } from '../services/upload-file/upload-file.service';
import { getUiMessage } from '../utils/messages';

describe('FileFieldStore', () => {
    let store: InstanceType<typeof FileFieldStore>;
    let service: SpyObject<DotFileFieldUploadService>;

    beforeEach(() => {
        TestBed.configureTestingModule({
            providers: [
                FileFieldStore,
                provideHttpClient(),
                provideHttpClientTesting(),
                mockProvider(DotFileFieldUploadService),
                mockProvider(DotWorkflowActionsFireService)
            ]
        });

        store = TestBed.inject(FileFieldStore);
        service = TestBed.inject(DotFileFieldUploadService) as SpyObject<DotFileFieldUploadService>;
    });

    it('should be created', () => {
        expect(store).toBeTruthy();
    });

    describe('Method: initLoad', () => {
        it('should init the state properly for File input', () => {
            store.initLoad({
                inputType: 'File',
                fieldVariable: 'myVar'
            });

            expect(store.inputType()).toEqual('File');
            expect(store.fieldVariable()).toEqual('myVar');
            expect(store.allowExistingFile()).toBe(true);
            expect(store.allowURLImport()).toBe(true);
            expect(store.allowCreateFile()).toBe(true);
            expect(store.allowGenerateImg()).toBe(false);
            expect(store.acceptedFiles().length).toBe(0);
            expect(store.maxFileSize()).toBeNull();
        });

        it('should init the state properly for Image input', () => {
            store.initLoad({
                inputType: 'Image',
                fieldVariable: 'myVar'
            });

            expect(store.inputType()).toEqual('Image');
            expect(store.fieldVariable()).toEqual('myVar');
            expect(store.allowExistingFile()).toBe(true);
            expect(store.allowURLImport()).toBe(true);
            expect(store.allowCreateFile()).toBe(false);
            expect(store.allowGenerateImg()).toBe(true);
            expect(store.acceptedFiles()).toContain('image/*');
            expect(store.maxFileSize()).toBeNull();
        });

        it('should init the state properly for Binary input', () => {
            store.initLoad({
                inputType: 'Binary',
                fieldVariable: 'myVar'
            });

            expect(store.inputType()).toEqual('Binary');
            expect(store.fieldVariable()).toEqual('myVar');
            expect(store.allowExistingFile()).toBe(false);
            expect(store.allowURLImport()).toBe(true);
            expect(store.allowCreateFile()).toBe(true);
            expect(store.allowGenerateImg()).toBe(true);
            expect(store.acceptedFiles().length).toBe(0);
            expect(store.maxFileSize()).toBeNull();
        });
    });

    describe('Method: setUIMessage', () => {
        it('should set uiMessage with valid UIMessage object', () => {
            const uiMessage: UIMessage = {
                message: 'test message',
                severity: 'info',
                icon: 'pi pi-upload'
            };

            store.setUIMessage(uiMessage);

            expect(store.uiMessage()).toEqual({
                message: 'test message',
                severity: 'info',
                icon: 'pi pi-upload',
                args: [`${store.maxFileSize()}`, store.acceptedFiles().join(', ')]
            });
        });
    });

    describe('Method: setValue', () => {
        it('should update the store value without altering preview state', () => {
            store.setValue('saved-file-id');

            expect(store.value()).toBe('saved-file-id');
            expect(store.uploadedFile()).toBeNull();
            expect(store.fileStatus()).toBe('init');
        });
    });

    describe('Method: removeFile', () => {
        it('should set the state properly when removeFile is called', fakeAsync(() => {
            const mockContentlet = NEW_FILE_MOCK.entity;
            service.uploadFile.mockReturnValue(of({ source: 'contentlet', file: mockContentlet }));

            const file = new File([''], 'filename', { type: 'text/plain' });
            Object.defineProperty(file, 'size', { value: 5000 });

            store.handleUploadFile(file);

            tick(50);

            store.removeFile();
            expect(store.value()).toBe('');
            expect(store.fileStatus()).toBe('init');
            expect(store.uiMessage()).toBe(getUiMessage('DEFAULT'));
            expect(store.uploadedFile()).toBeNull();
        }));
    });

    describe('Method: setDropZoneState', () => {
        it('should set dropZoneActive to true', () => {
            store.setDropZoneState(true);
            expect(store.dropZoneActive()).toBe(true);
        });

        it('should set dropZoneActive to false', () => {
            store.setDropZoneState(false);
            expect(store.dropZoneActive()).toBe(false);
        });
    });

    describe('Method: handleUploadFile', () => {
        it('should does not call uploadService with maxFileSize exceeded', fakeAsync(() => {
            store.setMaxSizeFile(10000);

            tick(50);

            const file = new File([''], 'filename', { type: 'text/plain' });
            Object.defineProperty(file, 'size', { value: 20000 });

            store.handleUploadFile(file);
            expect(service.uploadFile).not.toHaveBeenCalled();
        }));

        it('should set state properly with maxFileSize exceeded', fakeAsync(() => {
            store.setMaxSizeFile(10000);

            tick(50);

            const file = new File([''], 'filename', { type: 'text/plain' });
            Object.defineProperty(file, 'size', { value: 20000 });

            store.handleUploadFile(file);
            expect(store.dropZoneActive()).toBe(true);
            expect(store.fileStatus()).toBe('init');
            expect(store.uiMessage()).toEqual({
                ...getUiMessage('MAX_FILE_SIZE_EXCEEDED'),
                args: ['10000']
            });
        }));

        it('should call uploadService with maxFileSize not exceeded', fakeAsync(() => {
            const mockContentlet = NEW_FILE_MOCK.entity;
            service.uploadFile.mockReturnValue(of({ source: 'contentlet', file: mockContentlet }));

            store.setMaxSizeFile(10000);

            tick(50);

            const file = new File([''], 'filename', { type: 'text/plain' });
            Object.defineProperty(file, 'size', { value: 5000 });

            store.handleUploadFile(file);
            expect(service.uploadFile).toHaveBeenCalledWith({
                file,
                acceptedFiles: [],
                maxSize: '10000',
                uploadType: 'dotasset'
            });
        }));

        it('should set state properly with maxFileSize not exceeded', fakeAsync(() => {
            const mockContentlet = NEW_FILE_MOCK.entity;
            service.uploadFile.mockReturnValue(of({ source: 'contentlet', file: mockContentlet }));

            store.setMaxSizeFile(10000);

            tick(50);

            const file = new File([''], 'filename', { type: 'text/plain' });
            Object.defineProperty(file, 'size', { value: 5000 });

            store.handleUploadFile(file);
            expect(store.value()).toBe(mockContentlet.identifier);
            expect(store.fileStatus()).toBe('preview');
            expect(store.uploadedFile()).toEqual({
                source: 'contentlet',
                file: mockContentlet
            });
        }));

        it('should set state properly with an error calling uploadFile', () => {
            service.uploadFile.mockReturnValue(throwError(() => 'error'));

            const file = new File([''], 'filename', { type: 'text/plain' });
            store.handleUploadFile(file);

            expect(service.uploadFile).toHaveBeenCalledWith({
                file,
                uploadType: 'dotasset',
                acceptedFiles: [],
                maxSize: null
            });
            expect(store.fileStatus()).toBe('init');
            expect(store.uiMessage()).toEqual(getUiMessage('SERVER_ERROR'));
        });
    });

    describe('Method: getAssetData', () => {
        it('should call getContentById', () => {
            const mockContentlet = NEW_FILE_MOCK.entity;
            service.getContentById.mockReturnValue(of(mockContentlet));

            store.getAssetData({ identifier: mockContentlet.identifier, languageId: '2' });
            expect(service.getContentById).toHaveBeenCalledWith(mockContentlet.identifier, '2');
        });

        it('should set state properly', () => {
            const mockContentlet = NEW_FILE_MOCK.entity;
            service.getContentById.mockReturnValue(of(mockContentlet));

            store.getAssetData({ identifier: mockContentlet.identifier, languageId: '2' });
            expect(store.value()).toBe(mockContentlet.identifier);
            expect(store.fileStatus()).toBe('preview');
            expect(store.uploadedFile()).toEqual({
                source: 'contentlet',
                file: mockContentlet
            });
        });

        it('should be loading, not uploading, while the stored asset is fetched (#38884)', () => {
            service.getContentById.mockReturnValue(new Subject());

            store.getAssetData({ identifier: 'id' });

            expect(store.fileStatus()).toBe('loading');
            expect(store.isLoading()).toBe(true);
            expect(store.isUploading()).toBe(false);
        });

        it('should set state properly with an error calling getAssetData', () => {
            service.getContentById.mockReturnValue(throwError(() => 'error'));

            store.getAssetData({ identifier: 'id' });

            expect(service.getContentById).toHaveBeenCalledWith('id', undefined);
            expect(store.fileStatus()).toBe('init');
            expect(store.isLoading()).toBe(false);
            expect(store.uiMessage()).toEqual(getUiMessage('SERVER_ERROR'));
        });
    });

    describe('Method: publishEditedAsset', () => {
        let fire: SpyObject<DotWorkflowActionsFireService>;
        const TEMP = { id: 'temp_1', fileName: 'edited.png' } as DotCMSTempFile;
        const ASSET = {
            identifier: 'ref-id',
            inode: 'ref-inode',
            languageId: 1
        } as DotCMSContentlet;

        beforeEach(() => {
            fire = TestBed.inject(
                DotWorkflowActionsFireService
            ) as SpyObject<DotWorkflowActionsFireService>;
            // Hydrate the preview with a referenced dotAsset.
            service.getContentById.mockReturnValue(of(ASSET));
            store.getAssetData({ identifier: 'ref-id' });
        });

        it('publishes a new version of the referenced dotAsset in its own language', () => {
            fire.publishContentletByIdentifier.mockReturnValue(of(ASSET));

            store.publishEditedAsset(TEMP);

            expect(fire.publishContentletByIdentifier).toHaveBeenCalledWith(
                { identifier: 'ref-id', asset: 'temp_1' },
                1
            );
        });

        it('targets the fileAsset field for a legacy FileAsset reference', () => {
            service.getContentById.mockReturnValue(of({ ...ASSET, titleImage: 'fileAsset' }));
            store.getAssetData({ identifier: 'ref-id' });
            fire.publishContentletByIdentifier.mockReturnValue(of(ASSET));

            store.publishEditedAsset(TEMP);

            expect(fire.publishContentletByIdentifier).toHaveBeenCalledWith(
                { identifier: 'ref-id', fileAsset: 'temp_1' },
                1
            );
        });

        it('refreshes the preview from the new version without changing the value', () => {
            const newVersion = { ...ASSET, inode: 'new-inode' };
            fire.publishContentletByIdentifier.mockReturnValue(of(ASSET));
            service.getContentById.mockReturnValue(of(newVersion));

            store.publishEditedAsset(TEMP);

            // In the language just published, whatever the language of the session is.
            expect(service.getContentById).toHaveBeenLastCalledWith('ref-id', '1');
            expect(store.uploadedFile()).toEqual({ source: 'contentlet', file: newVersion });
            expect(store.value()).toBe('ref-id');
            expect(store.fileStatus()).toBe('preview');
        });

        it('surfaces a server error when the publish fails', () => {
            fire.publishContentletByIdentifier.mockReturnValue(throwError(() => 'error'));

            store.publishEditedAsset(TEMP);

            expect(store.uiMessage()).toEqual(getUiMessage('SERVER_ERROR'));
        });

        it('surfaces a message and does not publish without a referenced asset', () => {
            store.removeFile();

            store.publishEditedAsset(TEMP);

            expect(fire.publishContentletByIdentifier).not.toHaveBeenCalled();
            expect(store.uiMessage()).toEqual(getUiMessage('SERVER_ERROR'));
        });
    });

    describe('Method: applyEditedImage', () => {
        const TEMP = { id: 'temp_1', fileName: 'edited.png' } as DotCMSTempFile;
        const ASSET = {
            identifier: 'ref-id',
            inode: 'ref-inode',
            languageId: 1
        } as DotCMSContentlet;
        let fire: SpyObject<DotWorkflowActionsFireService>;

        beforeEach(() => {
            fire = TestBed.inject(
                DotWorkflowActionsFireService
            ) as SpyObject<DotWorkflowActionsFireService>;
            fire.publishContentletByIdentifier.mockReturnValue(of(ASSET));
            service.getContentById.mockReturnValue(of(ASSET));
        });

        it('routes Binary edits to the inline apply (no asset publish)', () => {
            store.initLoad({ fieldVariable: 'bin', inputType: 'Binary' });

            store.applyEditedImage(of(TEMP));

            expect(fire.publishContentletByIdentifier).not.toHaveBeenCalled();
            expect(store.value()).toBe('temp_1');
            expect(store.uploadedFile()).toEqual({ source: 'temp', file: TEMP });
        });

        it('routes Image/File edits to the referenced-asset publish', () => {
            store.initLoad({ fieldVariable: 'img', inputType: 'Image' });
            store.getAssetData({ identifier: 'ref-id' }); // hydrate the referenced contentlet

            store.applyEditedImage(of(TEMP));

            expect(fire.publishContentletByIdentifier).toHaveBeenCalledWith(
                { identifier: 'ref-id', asset: 'temp_1' },
                1
            );
        });

        it('ignores a closed editor (null) without persisting', () => {
            store.initLoad({ fieldVariable: 'img', inputType: 'Image' });

            store.applyEditedImage(of(null));

            expect(fire.publishContentletByIdentifier).not.toHaveBeenCalled();
        });

        it('surfaces a server error when the launcher stream fails', () => {
            store.initLoad({ fieldVariable: 'img', inputType: 'Image' });

            store.applyEditedImage(throwError(() => 'error'));

            expect(store.uiMessage()).toEqual(getUiMessage('SERVER_ERROR'));
        });
    });

    describe('Text preview of editableAsText files', () => {
        const LIMIT = 1024 * 1024;
        let http: HttpTestingController;

        const textTempFile = (size: number | undefined): DotCMSTempFile => ({
            ...TEMP_FILE_MOCK,
            id: 'temp_text',
            fileName: 'export.csv',
            mimeType: 'text/csv',
            referenceUrl: '/dA/temp_text/tmp/export.csv',
            length: size,
            metadata: {
                ...TEMP_FILE_MOCK.metadata,
                contentType: 'text/csv',
                editableAsText: true,
                fileSize: size,
                length: size
            }
        });

        const textContentlet = (size: number): DotCMSContentlet =>
            ({
                identifier: 'file-id',
                inode: 'file-inode',
                fileAssetVersion: '/dA/file-inode/fileAsset/export.csv',
                metaData: {
                    contentType: 'text/csv',
                    editableAsText: true,
                    fileSize: size,
                    length: size
                }
            }) as unknown as DotCMSContentlet;

        const upload = (file: DotCMSTempFile) => {
            store.initLoad({ inputType: 'Binary', fieldVariable: 'fileAsset' });
            service.uploadFile.mockReturnValue(of({ source: 'temp', file }));
            store.handleUploadFile(new File(['a,b'], 'export.csv', { type: 'text/csv' }));
        };

        beforeEach(() => {
            http = TestBed.inject(HttpTestingController);
        });

        afterEach(() => {
            http.verify();
        });

        describe('after an upload', () => {
            it('C1: downloads the text of a small file and shows it', () => {
                const file = textTempFile(2048);
                upload(file);

                http.expectOne(file.referenceUrl).flush('a,b');

                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(file.id);
                expect(store.uploadedFile()?.file.content).toBe('a,b');
            });

            it('C2: still downloads a file of exactly the limit', () => {
                const file = textTempFile(LIMIT);
                upload(file);

                http.expectOne(file.referenceUrl).flush('a,b');

                expect(store.uploadedFile()?.file.content).toBe('a,b');
            });

            it('C3: does not download a file one byte over the limit', () => {
                const file = textTempFile(LIMIT + 1);
                upload(file);

                http.expectNone(file.referenceUrl);
                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(file.id);
                expect(store.uploadedFile()?.file.content).toBeUndefined();
            });

            it('C4: does not download a 332MB csv', () => {
                const file = textTempFile(332 * 1024 * 1024);
                upload(file);

                http.expectNone(file.referenceUrl);
                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(file.id);
            });

            it('C5: downloads as before when the size is unknown', () => {
                const file = textTempFile(undefined);
                upload(file);

                http.expectOne(file.referenceUrl).flush('a,b');

                expect(store.uploadedFile()?.file.content).toBe('a,b');
            });

            it('C6: keeps the upload when the text download fails', () => {
                const file = textTempFile(2048);
                upload(file);

                http.expectOne(file.referenceUrl).error(new ProgressEvent('error'));

                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(file.id);
                expect(store.uploadedFile()?.file.content).toBeUndefined();
                expect(store.uiMessage()).toEqual(getUiMessage('DEFAULT'));
            });

            it('C3b: uses the temp file length when the metadata has no fileSize', () => {
                const file = textTempFile(LIMIT + 1);
                upload({ ...file, metadata: { ...file.metadata, fileSize: undefined } });

                http.expectNone(file.referenceUrl);
                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(file.id);
            });

            it('C8: does not download a file that is not editable as text', () => {
                store.initLoad({ inputType: 'Binary', fieldVariable: 'fileAsset' });
                service.uploadFile.mockReturnValue(of({ source: 'temp', file: TEMP_FILE_MOCK }));
                store.handleUploadFile(new File(['%PDF'], 'doc.pdf'));

                http.expectNone(TEMP_FILE_MOCK.referenceUrl);
                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(TEMP_FILE_MOCK.id);
            });
        });

        describe('applyTempFile', () => {
            it('C9: does not download a file over the limit', () => {
                const file = textTempFile(2 * LIMIT);

                store.applyTempFile(file);

                http.expectNone(file.referenceUrl);
                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(file.id);
            });

            it('C10: keeps the file when the text download fails', () => {
                const file = textTempFile(2048);

                store.applyTempFile(file);
                http.expectOne(file.referenceUrl).error(new ProgressEvent('error'));

                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe(file.id);
                expect(store.uploadedFile()?.file.content).toBeUndefined();
                expect(store.uiMessage()).toEqual(getUiMessage('DEFAULT'));
            });
        });

        describe('setFileFromContentlet', () => {
            it('C11: does not download a saved file over the limit', () => {
                const contentlet = textContentlet(2 * LIMIT);

                store.setFileFromContentlet({
                    contentlet,
                    fieldVariable: 'fileAsset',
                    value: 'file-id'
                });

                http.expectNone(contentlet.fileAssetVersion);
                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe('file-id');
                expect(store.uploadedFile()?.file.content).toBeUndefined();
            });

            it('C11b: does not show a field of the contentlet called content as the text', () => {
                const contentlet = {
                    ...textContentlet(2 * LIMIT),
                    content: 'text of another field'
                } as DotCMSContentlet;

                store.setFileFromContentlet({
                    contentlet,
                    fieldVariable: 'fileAsset',
                    value: 'file-id'
                });

                http.expectNone(contentlet.fileAssetVersion);
                expect(store.uploadedFile()?.file.content).toBeUndefined();
            });

            it('C21: gives no text to an editable file without a version URL', () => {
                const contentlet = {
                    ...textContentlet(2048),
                    fileAssetVersion: undefined
                } as DotCMSContentlet;

                store.setFileFromContentlet({
                    contentlet,
                    fieldVariable: 'fileAsset',
                    value: 'file-id'
                });

                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe('file-id');
                expect(store.uploadedFile()?.file.content).toBeUndefined();
            });

            it('C12: downloads the text of a small saved file', () => {
                const contentlet = textContentlet(2048);

                store.setFileFromContentlet({
                    contentlet,
                    fieldVariable: 'fileAsset',
                    value: 'file-id'
                });
                http.expectOne(contentlet.fileAssetVersion).flush('a,b');

                expect(store.fileStatus()).toBe('preview');
                expect(store.uploadedFile()?.file.content).toBe('a,b');
            });

            it('C13: keeps the saved file without an error when the text download fails', () => {
                const contentlet = textContentlet(2048);

                store.setFileFromContentlet({
                    contentlet,
                    fieldVariable: 'fileAsset',
                    value: 'file-id'
                });
                http.expectOne(contentlet.fileAssetVersion).error(new ProgressEvent('error'));

                expect(store.fileStatus()).toBe('preview');
                expect(store.value()).toBe('file-id');
                expect(store.uploadedFile()?.file.content).toBeUndefined();
                expect(store.uiMessage()).toEqual(getUiMessage('DEFAULT'));
            });
        });
    });
});
