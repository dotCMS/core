import { fetchRemoteFile } from './remote-file';
import { executeRequest, type RequestCoreContext, type RequestOptions } from './request-engine';

export {
    isBinaryResponseEnvelope,
    toRequestPolicy,
    type BinaryResponseEnvelope,
    type RemoteFileFetcher,
    type RemoteFileRequest,
    type RequestApproval,
    type RequestApprovalOptions,
    type RequestCallEvent,
    type RequestCoreContext,
    type RequestOptions,
    type RequestPolicy,
    type ResponseBodyInfo
} from './request-engine';

/**
 * The shared request core with Node's defaults: a `url` file field is downloaded through
 * {@link fetchRemoteFile}, which refuses private and loopback addresses. This is the
 * `requestCore` `@dotcms/ai/adapter` has always exported; the logic itself lives in the
 * environment-neutral `executeRequest` (`request-engine.ts`), which a browser bundle uses
 * without this file's Node imports.
 */
export function requestCore(options: RequestOptions, ctx: RequestCoreContext): Promise<unknown> {
    return executeRequest(options, {
        ...ctx,
        fetchRemoteFile: ctx.fetchRemoteFile ?? fetchRemoteFile
    });
}
