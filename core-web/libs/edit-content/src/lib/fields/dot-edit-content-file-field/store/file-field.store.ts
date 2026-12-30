import { tapResponse } from '@ngrx/operators';
import { patchState, signalStore, withComputed, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { EMPTY, Observable, of, pipe } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { computed, DestroyRef, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { catchError, filter, map, switchMap, tap } from 'rxjs/operators';

import { DotWorkflowActionsFireService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSTempFile, DotFileMetadata } from '@dotcms/dotcms-models';

import {
    INPUT_TYPE,
    INPUT_TYPES,
    UPLOAD_TYPE,
    FILE_STATUS,
    UIMessage,
    UploadedFile
} from '../../../models/dot-edit-content-file.model';
import { INPUT_CONFIG } from '../dot-edit-content-file-field.const';
import { DotFileFieldUploadService } from '../services/upload-file/upload-file.service';
import { getUiMessage } from '../utils/messages';

export interface FileFieldState {
    value: string;
    inputType: INPUT_TYPE | null;
    uploadType: UPLOAD_TYPE;
    fileStatus: FILE_STATUS;
    dropZoneActive: boolean;
    isEnterprise: boolean;
    isAIPluginInstalled: boolean;
    allowURLImport: boolean;
    allowGenerateImg: boolean;
    allowExistingFile: boolean;
    allowCreateFile: boolean;
    uiMessage: UIMessage;
    acceptedFiles: string[];
    maxFileSize: number | null;
    fieldVariable: string;
    uploadedFile: UploadedFile | null;
}

const initialState: FileFieldState = {
    value: '',
    inputType: null,
    uploadType: 'dotasset',
    fileStatus: 'init',
    dropZoneActive: false,
    isEnterprise: false,
    isAIPluginInstalled: false,
    allowURLImport: false,
    allowGenerateImg: false,
    allowExistingFile: false,
    allowCreateFile: false,
    uiMessage: getUiMessage('DEFAULT'),
    acceptedFiles: [],
    maxFileSize: null,
    fieldVariable: '',
    uploadedFile: null
};

/**
 * Largest file, in bytes, whose text is downloaded to show it inline and edit it.
 * Bigger files get the thumbnail and metadata preview instead: downloading and
 * rendering a file of hundreds of megabytes freezes or crashes the browser.
 */
export const MAX_TEXT_PREVIEW_SIZE = 1024 * 1024;

/**
 * Whether the text of a file is downloaded for the inline preview: it must be
 * editable as text and not bigger than {@link MAX_TEXT_PREVIEW_SIZE}. A file whose
 * size is unknown is downloaded, as it always was.
 *
 * @param metadata the file metadata
 * @param fallbackSize size to use when the metadata has none (a temp file's `length`)
 */
const shouldLoadText = (metadata: DotFileMetadata | undefined, fallbackSize?: number): boolean => {
    if (!metadata?.editableAsText) {
        return false;
    }

    const size = metadata.fileSize ?? fallbackSize;

    return size == null || size <= MAX_TEXT_PREVIEW_SIZE;
};

/**
 * Resolves the file metadata from a contentlet, supporting FileAsset (`metaData`),
 * dotAsset (`assetMetaData`) and per-field (`{variable}MetaData`) shapes.
 */
const resolveContentletMetadata = (
    contentlet: DotCMSContentlet,
    fieldVariable: string
): DotFileMetadata => {
    const metadata =
        contentlet?.metaData ||
        contentlet?.['assetMetaData'] ||
        contentlet?.[`${fieldVariable}MetaData`];

    return (metadata || {}) as DotFileMetadata;
};

/**
 * Resolves the versioned file URL of a contentlet field, used to fetch the text
 * content of files flagged as `editableAsText`.
 */
const resolveContentletVersion = (
    contentlet: DotCMSContentlet,
    fieldVariable: string
): string | null => {
    return (
        contentlet?.['assetVersion'] ||
        contentlet?.fileAssetVersion ||
        contentlet?.[`${fieldVariable}Version`] ||
        null
    );
};

export const FileFieldStore = signalStore(
    { protectedState: false }, // TODO: remove when the unit tests are fixed
    withState(initialState),
    withComputed(({ fileStatus }) => ({
        isInit: computed(() => {
            const currentStatus = fileStatus();

            return currentStatus === 'init';
        }),
        isPreview: computed(() => {
            const currentStatus = fileStatus();

            return currentStatus === 'preview';
        }),
        isUploading: computed(() => {
            const currentStatus = fileStatus();

            return currentStatus === 'uploading';
        }),
        isLoading: computed(() => fileStatus() === 'loading')
    })),
    withMethods((store) => {
        const uploadService = inject(DotFileFieldUploadService);
        const workflowActionsFire = inject(DotWorkflowActionsFireService);
        const http = inject(HttpClient);

        /**
         * Fetches the text content of an `editableAsText` file so the preview can
         * render it inline. Returns the same file, without content, when the text is
         * not loaded (see {@link shouldLoadText}) or its download fails: the file is
         * already on the server, so it stays the field value and the preview shows
         * its metadata.
         *
         * @param file a temp file from an upload or the file editor
         */
        const hydrateTempContent = (file: DotCMSTempFile): Observable<DotCMSTempFile> => {
            if (!file?.referenceUrl || !shouldLoadText(file.metadata, file.length)) {
                return of(file);
            }

            return http.get(file.referenceUrl, { responseType: 'text' }).pipe(
                map((content) => ({ ...file, content })),
                catchError(() => of(file))
            );
        };

        return {
            /**
             * initLoad is used to init load
             * @param initState
             */
            initLoad: (initState: {
                inputType: INPUT_TYPE;
                fieldVariable: FileFieldState['fieldVariable'];
                isAIPluginInstalled?: boolean;
                systemOptionsOverrides?: Partial<
                    Pick<FileFieldState, 'allowURLImport' | 'allowCreateFile' | 'allowGenerateImg'>
                >;
            }) => {
                const { inputType, fieldVariable, isAIPluginInstalled, systemOptionsOverrides } =
                    initState;

                const actions = INPUT_CONFIG[inputType] || {};

                patchState(store, {
                    inputType,
                    fieldVariable,
                    isAIPluginInstalled,
                    // Binary fields upload to the temp endpoint (legacy contract);
                    // File/Image fields create a dotAsset contentlet directly.
                    uploadType: inputType === INPUT_TYPES.Binary ? 'temp' : 'dotasset',
                    ...actions,
                    // Saved field-variable settings override the static INPUT_CONFIG defaults
                    ...systemOptionsOverrides
                });
            },
            /**
             * Sets the maximum file size allowed for uploads.
             *
             * @param {number} maxFileSize - The maximum file size.
             */
            setMaxSizeFile: (maxFileSize: number) => {
                patchState(store, {
                    maxFileSize
                });
            },
            /**
             * Syncs the store value with the reactive form without altering preview state.
             * Mirrors the legacy binary field {@link DotBinaryFieldStore.setValue} contract
             * so mount-time store ticks stay aligned with `writeValue`.
             */
            setValue: (value: string) => {
                patchState(store, { value });
            },
            /**
             * setUIMessage is used to set uiMessage
             * @param uiMessage
             */
            setUIMessage: (uiMessage: UIMessage) => {
                const acceptedFiles = store.acceptedFiles();
                const maxFileSize = store.maxFileSize();

                patchState(store, {
                    uiMessage: {
                        ...uiMessage,
                        args: [`${maxFileSize}`, acceptedFiles.join(', ')]
                    }
                });
            },
            /**
             * removeFile is used to remove file
             * @param
             */
            removeFile: () => {
                patchState(store, {
                    uploadedFile: null,
                    value: '',
                    fileStatus: 'init',
                    uiMessage: getUiMessage('DEFAULT')
                });
            },
            /**
             * setDropZoneState is used to set dropZoneActive
             * @param state
             */
            setDropZoneState: (state: boolean) => {
                patchState(store, {
                    dropZoneActive: state
                });
            },
            /**
             * setPreviewFile is used to set previewFile
             * @param file uploaded file
             */
            setPreviewFile: (file: UploadedFile) => {
                patchState(store, {
                    fileStatus: 'preview',
                    uploadedFile: file,
                    value: file.source === 'temp' ? file.file.id : file.file.identifier
                });
            },
            /**
             * handleUploadFile is used to upload file
             * @param File
             */
            handleUploadFile: rxMethod<File>(
                pipe(
                    tap(() => {
                        patchState(store, {
                            dropZoneActive: false,
                            fileStatus: 'uploading'
                        });
                    }),
                    filter((file) => {
                        const maxFileSize = store.maxFileSize();

                        if (maxFileSize && file.size > maxFileSize) {
                            patchState(store, {
                                fileStatus: 'init',
                                dropZoneActive: true,
                                uiMessage: {
                                    ...getUiMessage('MAX_FILE_SIZE_EXCEEDED'),
                                    args: [`${maxFileSize}`]
                                }
                            });

                            return false;
                        }

                        return true;
                    }),
                    switchMap((file) => {
                        return uploadService
                            .uploadFile({
                                file,
                                uploadType: store.uploadType(),
                                acceptedFiles: store.acceptedFiles(),
                                maxSize: store.maxFileSize() ? `${store.maxFileSize()}` : null
                            })
                            .pipe(
                                switchMap((uploadedFile) =>
                                    uploadedFile.source === 'temp'
                                        ? hydrateTempContent(uploadedFile.file).pipe(
                                              map(
                                                  (hydrated) =>
                                                      ({
                                                          source: 'temp',
                                                          file: hydrated
                                                      }) as UploadedFile
                                              )
                                          )
                                        : of(uploadedFile)
                                ),
                                tapResponse({
                                    next: (uploadedFile) => {
                                        patchState(store, {
                                            fileStatus: 'preview',
                                            value:
                                                uploadedFile.source === 'temp'
                                                    ? uploadedFile.file.id
                                                    : uploadedFile.file.identifier,
                                            uploadedFile
                                        });
                                    },
                                    error: () => {
                                        patchState(store, {
                                            fileStatus: 'init',
                                            uiMessage: getUiMessage('SERVER_ERROR')
                                        });
                                    }
                                })
                            );
                    })
                )
            ),
            /**
             * applyTempFile applies an edited/generated temp file to the preview.
             * Used by the image editor round-trip to swap the current asset.
             * @param tempFile temp file returned by the image editor
             */
            applyTempFile: rxMethod<DotCMSTempFile>(
                pipe(
                    filter((tempFile) => !!tempFile),
                    tap(() => {
                        patchState(store, { fileStatus: 'uploading' });
                    }),
                    // hydrateTempContent never errors: a failed text download keeps the file
                    switchMap((tempFile) =>
                        hydrateTempContent(tempFile).pipe(
                            tap((file) => {
                                patchState(store, {
                                    fileStatus: 'preview',
                                    value: file.id,
                                    uploadedFile: { source: 'temp', file }
                                });
                            })
                        )
                    )
                )
            ),
            /**
             * publishEditedAsset versions the referenced asset (Image/File fields).
             *
             * Image/File fields store only an `identifier` referencing a separate
             * `dotAsset`/`FileAsset` contentlet (the binary lives in its `asset` /
             * `fileAsset` field). Saving an edit checks in and publishes a NEW version
             * of that referenced contentlet in its own language, then re-hydrates the
             * preview. The field value (the identifier) is unchanged, so the reference
             * is preserved and other content sharing the asset sees the update.
             *
             * `switchMap` serializes concurrent saves: a re-triggered edit cancels an
             * in-flight publish+refresh instead of racing it.
             * @param tempFile edited image staged as a temp file by the image editor
             */
            publishEditedAsset: rxMethod<DotCMSTempFile>(
                pipe(
                    switchMap((tempFile) => {
                        const uploaded = store.uploadedFile();

                        // Only a resolved dotAsset/FileAsset reference can be versioned;
                        // reaching here without one is unexpected — surface it instead of
                        // silently discarding the edit.
                        if (uploaded?.source !== 'contentlet') {
                            patchState(store, { uiMessage: getUiMessage('SERVER_ERROR') });

                            return EMPTY;
                        }

                        const { identifier, languageId } = uploaded.file;
                        // The binary field variable differs by referenced type: `asset`
                        // for a dotAsset, `fileAsset` for a legacy FileAsset. titleImage
                        // carries the server-computed field name; default to `asset`.
                        const fieldVariable = (uploaded.file['titleImage'] as string) || 'asset';

                        patchState(store, { fileStatus: 'uploading' });

                        return workflowActionsFire
                            .publishContentletByIdentifier<DotCMSContentlet>(
                                { identifier, [fieldVariable]: tempFile.id },
                                languageId
                            )
                            .pipe(
                                // The version just published, not the one in the session language.
                                switchMap(() =>
                                    uploadService.getContentById(identifier, String(languageId))
                                ),
                                tapResponse({
                                    next: (file) => {
                                        patchState(store, {
                                            fileStatus: 'preview',
                                            value: file.identifier,
                                            uploadedFile: { source: 'contentlet', file }
                                        });
                                    },
                                    error: () => {
                                        patchState(store, {
                                            fileStatus: 'preview',
                                            uiMessage: getUiMessage('SERVER_ERROR')
                                        });
                                    }
                                })
                            );
                    })
                )
            ),
            /**
             * setFileFromContentlet hydrates the preview from a saved contentlet.
             * Used by the binary web component, which receives the contentlet
             * imperatively (no reactive form value to drive {@link getAssetData}).
             *
             * The text of an `editableAsText` file is downloaded only when
             * {@link shouldLoadText} allows it. When it is too big, has no URL or fails
             * to download, the file keeps no `content`, so the preview shows its
             * metadata and the editor can't open it empty.
             * @param params contentlet, field variable and the stored value
             */
            setFileFromContentlet: rxMethod<{
                contentlet: DotCMSContentlet;
                fieldVariable: string;
                value: string;
            }>(
                pipe(
                    tap(() => {
                        patchState(store, { fileStatus: 'uploading' });
                    }),
                    switchMap(({ contentlet, fieldVariable, value }) => {
                        const metadata = resolveContentletMetadata(contentlet, fieldVariable);
                        const versionUrl = resolveContentletVersion(contentlet, fieldVariable);
                        const content$: Observable<string | undefined> = !metadata.editableAsText
                            ? of('')
                            : versionUrl && shouldLoadText(metadata, metadata.length)
                              ? http
                                    .get(versionUrl, { responseType: 'text' })
                                    .pipe(catchError(() => of(undefined)))
                              : of(undefined);

                        return content$.pipe(
                            tap((content) => {
                                patchState(store, {
                                    fileStatus: 'preview',
                                    value,
                                    uploadedFile: {
                                        source: 'contentlet',
                                        file: {
                                            ...contentlet,
                                            metaData: metadata,
                                            // Set even when undefined: the contentlet may have
                                            // a field of its own called `content`
                                            content,
                                            fieldVariable
                                        }
                                    }
                                });
                            })
                        );
                    })
                )
            ),
            /**
             * Loads the asset a File or Image field references.
             * @param params the asset identifier, and the language of the content that references it
             */
            getAssetData: rxMethod<{ identifier: string; languageId?: string }>(
                pipe(
                    tap(() => {
                        // `loading`, not `uploading`: this is the stored asset, not one the
                        // author picked. Success and error both leave this status.
                        patchState(store, { fileStatus: 'loading' });
                    }),
                    switchMap(({ identifier, languageId }) => {
                        return uploadService.getContentById(identifier, languageId).pipe(
                            tapResponse({
                                next: (file) => {
                                    patchState(store, {
                                        fileStatus: 'preview',
                                        value: file.identifier,
                                        uploadedFile: { source: 'contentlet', file }
                                    });
                                },
                                error: () => {
                                    patchState(store, {
                                        fileStatus: 'init',
                                        uiMessage: getUiMessage('SERVER_ERROR')
                                    });
                                }
                            })
                        );
                    })
                )
            )
        };
    }),
    withMethods((store) => {
        const destroyRef = inject(DestroyRef);

        return {
            /**
             * Consumes an image-editor launcher's close stream and persists the edit.
             *
             * Owns the whole apply flow so callers just hand over the launcher stream:
             * ignores a closed editor (null), routes by input type (Binary applies the
             * edit inline; Image/File version the referenced dotAsset/FileAsset), and
             * surfaces a server error if the stream fails. The subscription is torn
             * down with the store.
             *
             * @param result$ the launcher close stream emitting the edited temp file or null
             */
            applyEditedImage(result$: Observable<DotCMSTempFile | null>): void {
                result$
                    .pipe(
                        filter((tempFile): tempFile is DotCMSTempFile => !!tempFile),
                        takeUntilDestroyed(destroyRef)
                    )
                    .subscribe({
                        next: (tempFile) => {
                            if (store.inputType() === INPUT_TYPES.Binary) {
                                store.applyTempFile(tempFile);
                            } else {
                                store.publishEditedAsset(tempFile);
                            }
                        },
                        error: () => {
                            patchState(store, { uiMessage: getUiMessage('SERVER_ERROR') });
                        }
                    });
            }
        };
    })
);
