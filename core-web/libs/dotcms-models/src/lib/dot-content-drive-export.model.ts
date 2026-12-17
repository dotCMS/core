import { DotContentDriveSearchRequest } from './dot-content-drive.model';

/**
 * Body of `POST /api/v1/drive/export` in filter mode: the same request the listing sends to
 * `/api/v1/drive/search`. The server ignores its paging, sorting and folder flags.
 */
export interface DotContentDriveExportFilterRequest {
    query: DotContentDriveSearchRequest;
}

/** One selected contentlet: a language version, so the same identifier may appear once per language. */
export interface DotContentDriveExportContentlet {
    identifier: string;
    languageId: number;
}

/**
 * Body of `POST /api/v1/drive/export` in selection mode: the selected items of the site being
 * browsed. Folders are sent as `//host/path/` paths; contentlets as identifier and language.
 */
export interface DotContentDriveExportSelectionRequest {
    siteId: string;
    selection: {
        folders: string[];
        contentlets: DotContentDriveExportContentlet[];
    };
}

/** Body of `POST /api/v1/drive/export`: filter mode or selection mode. */
export type DotContentDriveExportRequest =
    | DotContentDriveExportFilterRequest
    | DotContentDriveExportSelectionRequest;

/**
 * A 200 from the export endpoint: the file and what the server says it holds.
 *
 * `fileName` comes from `Content-Disposition` (`filename*` decoded when present, else `filename`);
 * `contentlets` and `files` come from the `X-Export-Contentlets` and `X-Export-Files` headers.
 */
export interface DotContentDriveExportFile {
    kind: 'file';
    blob: Blob;
    fileName: string;
    contentlets: number;
    files: number;
}

/** A 204 from the export endpoint: nothing readable matched, so there is no file. */
export interface DotContentDriveExportEmpty {
    kind: 'empty';
}

/** What an export resolves to. */
export type DotContentDriveExportResult = DotContentDriveExportFile | DotContentDriveExportEmpty;
