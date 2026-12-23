import {
    createHttpFactory,
    mockProvider,
    SpectatorHttp,
    SpyObject
} from '@openng/spectator/vitest';
import { firstValueFrom, of, throwError } from 'rxjs';

import { HttpErrorResponse, HttpParams } from '@angular/common/http';

import {
    DotContentletService,
    DotLanguagesService,
    DotUploadFileService,
    DotUploadService
} from '@dotcms/data-access';
import { DotLanguage } from '@dotcms/dotcms-models';
import { createFakeContentlet } from '@dotcms/utils-testing';

import { DotFileFieldUploadService, UploadFileProps } from './upload-file.service';

import { TEMP_FILE_MOCK } from '../../../../utils/mocks';

describe('DotFileFieldUploadService', () => {
    let spectator: SpectatorHttp<DotFileFieldUploadService>;
    let dotUploadFileService: SpyObject<DotUploadFileService>;
    let dotContentletService: SpyObject<DotContentletService>;
    let tempFileService: SpyObject<DotUploadService>;

    const createHttp = createHttpFactory({
        service: DotFileFieldUploadService,
        providers: [
            mockProvider(DotUploadFileService),
            mockProvider(DotContentletService),
            mockProvider(DotUploadService),
            mockProvider(DotLanguagesService)
        ]
    });

    beforeEach(() => {
        spectator = createHttp();
        dotUploadFileService = spectator.inject(DotUploadFileService);
        dotContentletService = spectator.inject(DotContentletService);
        tempFileService = spectator.inject(DotUploadService);
    });

    it('should be created', () => {
        expect(spectator.service).toBeTruthy();
    });

    describe('uploadFile', () => {
        it('should upload a file with temp upload type', () => {
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = new File([''], 'test.png', { type: 'image/png' });
            const uploadType = 'temp';
            const params: UploadFileProps = { file, uploadType, acceptedFiles: [], maxSize: null };

            spectator.service.uploadFile(params).subscribe((result) => {
                expect(result.source).toBe('temp');
                expect(result.file).toBe(TEMP_FILE_MOCK);
                expect(tempFileService.uploadFile).toHaveBeenCalledTimes(1);
                expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                    file,
                    signal: undefined
                });
            });
        });

        it('should upload a file with temp upload type and abort signal', () => {
            const abortSignal = new AbortController().signal;
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = new File([''], 'test.png', { type: 'image/png' });
            const uploadType = 'temp';
            const params: UploadFileProps = {
                file,
                uploadType,
                acceptedFiles: [],
                maxSize: null,
                abortSignal
            };

            spectator.service.uploadFile(params).subscribe((result) => {
                expect(result.source).toBe('temp');
                expect(result.file).toBe(TEMP_FILE_MOCK);
                expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                    file,
                    signal: abortSignal
                });
            });
        });

        it('should upload a file with contentlet upload type when file is a File instance', () => {
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));

            const file = new File([''], 'test.png', { type: 'image/png' });
            const uploadType = 'dotasset';
            const params: UploadFileProps = { file, uploadType, acceptedFiles: [], maxSize: null };

            spectator.service.uploadFile(params).subscribe((result) => {
                expect(result.source).toBe('contentlet');
                expect(result.file).toBe(mockContentlet);
                expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(file);
            });
        });

        it('should upload a file with contentlet upload type when file is a string', () => {
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = 'temp-file-id';
            const uploadType = 'dotasset';
            const params: UploadFileProps = { file, uploadType, acceptedFiles: [], maxSize: null };

            spectator.service.uploadFile(params).subscribe((result) => {
                expect(result.source).toBe('contentlet');
                expect(result.file).toBe(mockContentlet);
                expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                    file,
                    signal: undefined
                });
                expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(
                    TEMP_FILE_MOCK.id
                );
            });
        });

        it('should upload a file with contentlet upload type when file is a string and has abort signal', () => {
            const abortSignal = new AbortController().signal;
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = 'temp-file-id';
            const uploadType = 'dotasset';
            const params: UploadFileProps = {
                file,
                uploadType,
                acceptedFiles: [],
                maxSize: null,
                abortSignal
            };

            spectator.service.uploadFile(params).subscribe((result) => {
                expect(result.source).toBe('contentlet');
                expect(result.file).toBe(mockContentlet);
                expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                    file,
                    signal: abortSignal
                });
                expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(
                    TEMP_FILE_MOCK.id
                );
            });
        });
    });

    describe('uploadTempFile', () => {
        it('should upload a file to temp service', () => {
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = new File([''], 'test.png', { type: 'image/png' });
            const acceptedFiles: string[] = [];

            spectator.service.uploadTempFile(file, acceptedFiles).subscribe((result) => {
                expect(result).toBe(TEMP_FILE_MOCK);
                expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                    file,
                    signal: undefined
                });
            });
        });

        it('should upload a file to temp service with abort signal', () => {
            const abortSignal = new AbortController().signal;
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = new File([''], 'test.png', { type: 'image/png' });
            const acceptedFiles: string[] = [];

            spectator.service
                .uploadTempFile(file, acceptedFiles, abortSignal)
                .subscribe((result) => {
                    expect(result).toBe(TEMP_FILE_MOCK);
                    expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                        file,
                        signal: abortSignal
                    });
                });
        });

        it('should throw error when file type is not accepted', async () => {
            const tempFile = { ...TEMP_FILE_MOCK, mimeType: 'application/pdf' };
            tempFileService.uploadFile.mockResolvedValue(tempFile);

            const file = new File([''], 'test.pdf', { type: 'application/pdf' });
            const acceptedFiles: string[] = ['image/png', 'image/jpeg'];

            // Awaited via firstValueFrom, not a fire-and-forget subscribe. The temp
            // upload is promise-backed, so the error arrives after the test body has
            // returned and the subscriber is already closed — rxjs then routes it to
            // reportUnhandledError instead of the error callback. Jest dropped that;
            // Vitest counts it as an unhandled error.
            await expect(
                firstValueFrom(spectator.service.uploadTempFile(file, acceptedFiles))
            ).rejects.toThrow('Invalid file type');
        });

        it('should accept file when acceptedFiles is empty', () => {
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = new File([''], 'test.png', { type: 'image/png' });
            const acceptedFiles: string[] = [];

            spectator.service.uploadTempFile(file, acceptedFiles).subscribe((result) => {
                expect(result).toBe(TEMP_FILE_MOCK);
            });
        });
    });

    describe('uploadDotAssetByFile', () => {
        it('should upload a file as dotAsset', () => {
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));

            const file = new File([''], 'test.png', { type: 'image/png' });
            const acceptedFiles: string[] = ['image/png'];

            spectator.service.uploadDotAssetByFile(file, acceptedFiles).subscribe((result) => {
                expect(result).toBe(mockContentlet);
                expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(file);
            });
        });

        it('should throw error when file type is not accepted', async () => {
            const mockContentlet = createFakeContentlet({
                mimeType: 'application/pdf',
                asset: '/dA/test-id/asset/test.pdf'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));

            const file = new File([''], 'test.pdf', { type: 'application/pdf' });
            const acceptedFiles: string[] = ['image/png', 'image/jpeg'];

            // Awaited via firstValueFrom, not a fire-and-forget subscribe. The temp
            // upload is promise-backed, so the error arrives after the test body has
            // returned and the subscriber is already closed — rxjs then routes it to
            // reportUnhandledError instead of the error callback. Jest dropped that;
            // Vitest counts it as an unhandled error.
            await expect(
                firstValueFrom(spectator.service.uploadDotAssetByFile(file, acceptedFiles))
            ).rejects.toThrow('Invalid file type');
        });
    });

    describe('uploadDotAssetByUrl', () => {
        it('should upload a file by URL as dotAsset', async () => {
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = 'temp-file-id';
            // TEMP_FILE_MOCK is a PDF, so 'image/png' made the mime check reject it and
            // this observable errored instead of emitting: every assertion below sat in
            // a `next` handler that never ran, and the throw surfaced as an unhandled
            // rxjs error that Jest dropped. Awaited so the test can actually fail.
            const acceptedFiles: string[] = ['application/pdf'];

            const result = await firstValueFrom(
                spectator.service.uploadDotAssetByUrl(file, acceptedFiles)
            );

            expect(result).toBe(mockContentlet);
            expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                file,
                signal: undefined
            });
            expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(
                TEMP_FILE_MOCK.id
            );
        });

        it('should upload a file by URL with abort signal', async () => {
            const abortSignal = new AbortController().signal;
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));
            tempFileService.uploadFile.mockResolvedValue(TEMP_FILE_MOCK);

            const file = 'temp-file-id';
            // See the previous test: TEMP_FILE_MOCK is a PDF.
            const acceptedFiles: string[] = ['application/pdf'];

            const result = await firstValueFrom(
                spectator.service.uploadDotAssetByUrl(file, acceptedFiles, abortSignal)
            );

            expect(result).toBe(mockContentlet);
            expect(tempFileService.uploadFile).toHaveBeenCalledWith({
                file,
                signal: abortSignal
            });
            expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(
                TEMP_FILE_MOCK.id
            );
        });

        it('should throw error when file type is not accepted', async () => {
            const tempFile = { ...TEMP_FILE_MOCK, mimeType: 'application/pdf' };
            tempFileService.uploadFile.mockResolvedValue(tempFile);

            const file = 'temp-file-id';
            const acceptedFiles: string[] = ['image/png', 'image/jpeg'];

            // Awaited via firstValueFrom, not a fire-and-forget subscribe. The temp
            // upload is promise-backed, so the error arrives after the test body has
            // returned and the subscriber is already closed — rxjs then routes it to
            // reportUnhandledError instead of the error callback. Jest dropped that;
            // Vitest counts it as an unhandled error.
            await expect(
                firstValueFrom(spectator.service.uploadDotAssetByUrl(file, acceptedFiles))
            ).rejects.toThrow('Invalid file type');
        });
    });

    describe('uploadDotAsset', () => {
        it('should upload a file and return contentlet', () => {
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));

            const file = new File([''], 'test.png', { type: 'image/png' });

            spectator.service.uploadDotAsset(file).subscribe((result) => {
                expect(result).toBe(mockContentlet);
                expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(file);
            });
        });

        it('should upload a file by string id and return contentlet', () => {
            const mockContentlet = createFakeContentlet({
                mimeType: 'image/png',
                asset: '/dA/test-id/asset/test.png'
            });
            dotUploadFileService.uploadDotAssetWithContent.mockReturnValue(of(mockContentlet));

            const fileId = 'temp-file-id';

            spectator.service.uploadDotAsset(fileId).subscribe((result) => {
                expect(result).toBe(mockContentlet);
                expect(dotUploadFileService.uploadDotAssetWithContent).toHaveBeenCalledWith(fileId);
            });
        });
    });

    describe('getContentById', () => {
        it('should get a contentlet by identifier', () => {
            const mockContentlet = createFakeContentlet({
                identifier: 'test-identifier',
                mimeType: 'image/png'
            });
            dotContentletService.getContentletByInodeWithContent.mockReturnValue(
                of(mockContentlet)
            );

            spectator.service.getContentById('test-identifier').subscribe((result) => {
                expect(result).toBe(mockContentlet);
                expect(dotContentletService.getContentletByInodeWithContent).toHaveBeenCalledWith(
                    'test-identifier'
                );
            });
        });

        it('should get a contentlet with content when editable as text', () => {
            const mockContentlet = createFakeContentlet({
                identifier: 'test-identifier',
                mimeType: 'text/plain',
                asset: '/dA/test-id/asset/test.txt',
                assetMetaData: {
                    editableAsText: true
                }
            });
            dotContentletService.getContentletByInodeWithContent.mockReturnValue(
                of(mockContentlet)
            );

            spectator.service.getContentById('test-identifier').subscribe((result) => {
                expect(result).toBe(mockContentlet);
                expect(dotContentletService.getContentletByInodeWithContent).toHaveBeenCalledWith(
                    'test-identifier'
                );
            });
        });

        describe('in the language of the content', () => {
            const ASSET = createFakeContentlet({ identifier: 'asset-id' });
            const notFound = () => throwError(() => new HttpErrorResponse({ status: 404 }));
            /** The language of each request, in order. */
            const requestedLanguages = () =>
                dotContentletService.getContentletByInodeWithContent.mock.calls.map(([, params]) =>
                    (params as HttpParams)?.get('language')
                );

            beforeEach(() => {
                dotContentletService.getContentletByInodeWithContent.mockReset();
                spectator
                    .inject(DotLanguagesService)
                    .getDefault.mockReturnValue(of({ id: 1 } as DotLanguage));
            });

            it('should ask for the version in that language', async () => {
                dotContentletService.getContentletByInodeWithContent.mockReturnValue(of(ASSET));

                const result = await firstValueFrom(
                    spectator.service.getContentById('asset-id', '2')
                );

                expect(result).toBe(ASSET);
                expect(requestedLanguages()).toEqual(['2']);
            });

            it('should fall back to the default language when it has no such version', async () => {
                dotContentletService.getContentletByInodeWithContent
                    .mockReturnValueOnce(notFound())
                    .mockReturnValueOnce(of(ASSET));

                const result = await firstValueFrom(
                    spectator.service.getContentById('asset-id', '2')
                );

                expect(result).toBe(ASSET);
                expect(requestedLanguages()).toEqual(['2', '1']);
            });

            it('should not ask twice when the content is in the default language', async () => {
                dotContentletService.getContentletByInodeWithContent.mockReturnValue(notFound());

                await expect(
                    firstValueFrom(spectator.service.getContentById('asset-id', '1'))
                ).rejects.toMatchObject({ status: 404 });
                expect(requestedLanguages()).toEqual(['1']);
            });

            it('should not fall back on any other error', async () => {
                dotContentletService.getContentletByInodeWithContent.mockReturnValue(
                    throwError(() => new HttpErrorResponse({ status: 500 }))
                );

                await expect(
                    firstValueFrom(spectator.service.getContentById('asset-id', '2'))
                ).rejects.toMatchObject({ status: 500 });
                expect(requestedLanguages()).toEqual(['2']);
            });
        });
    });
});
