import { DotCMSContentlet, DotCMSTempFile } from '@dotcms/dotcms-models';

export enum INPUT_TYPES {
    File = 'File',
    Image = 'Image',
    Binary = 'Binary'
}

export type INPUT_TYPE = `${INPUT_TYPES}`;

/**
 * - `loading`: the stored asset is being fetched to build the preview (#38884); the field shows
 *   its empty state, inert, under a loading overlay.
 * - `init`: empty, ready for a file.
 * - `uploading`: a file the author picked is being uploaded.
 * - `preview`: a file is set.
 */
export type FILE_STATUS = 'loading' | 'init' | 'uploading' | 'preview';

export type UPLOAD_TYPE = 'temp' | 'dotasset';

export interface UIMessage {
    message: string;
    severity: 'info' | 'error' | 'warning' | 'success';
    icon: string;
    args?: string[];
}

export type MESSAGES_TYPES =
    | 'DEFAULT'
    | 'SERVER_ERROR'
    | 'FILE_TYPE_MISMATCH'
    | 'MAX_FILE_SIZE_EXCEEDED'
    | 'MULTIPLE_FILES_DROPPED';

export type UIMessagesMap = Record<MESSAGES_TYPES, UIMessage>;

export type UploadedFile =
    | {
          source: 'temp';
          file: DotCMSTempFile;
      }
    | {
          source: 'contentlet';
          file: DotCMSContentlet;
      };

export interface DotPreviewResourceLink {
    key: string;
    value: string;
}
