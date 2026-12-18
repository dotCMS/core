import { buildApiAdapter, type ApiAdapterConfig } from './api-adapter';
import { fetchRemoteFile } from './remote-file';

import type { RequestOptions } from './request-core';
import type { Adapter } from '../sandbox/types';

export {
    type BinaryResponseEnvelope,
    type RequestOptions,
    type RequestPolicy,
    type RequestCallEvent,
    isBinaryResponseEnvelope
} from './request-core';
export type { ApiAdapterConfig } from './api-adapter';

/**
 * Create the "api" adapter for making authenticated HTTP calls to dotCMS.
 *
 * This is the dotCMS door out of the sandbox. The adapter's single `request` method is a
 * thin wrapper over the shared request core — so a request driven by the sandboxed
 * `api.request` and one driven by the runtime's direct `request()` are byte-for-byte the
 * same code path (one auth path, one allow-list, one error model). Auth tokens are injected
 * by the host — never exposed to the sandbox. A `url` file field is downloaded with Node's
 * {@link fetchRemoteFile} unless the config supplies its own fetcher.
 */
export function createApiAdapter(config: ApiAdapterConfig): Adapter {
    return buildApiAdapter({
        ...config,
        fetchRemoteFile: config.fetchRemoteFile ?? fetchRemoteFile
    });
}

/**
 * The dotCMS adapter — the building block exported from `@dotcms/ai/adapter`.
 *
 * Returns both the underlying {@link Adapter} (for the sandbox) and a direct `request`
 * function (the no-worker path). A power-user can wrap this value — e.g. with an allow-list —
 * before handing it to the runtime, because it is a plain object you can compose.
 */
export interface DotCMSAdapter {
    /** The adapter object the sandbox executor consumes (`api.request` inside sandbox code). */
    adapter: Adapter;
    /** The direct, no-worker request path — the same shared core the sandbox bridges to. */
    request(options: RequestOptions): Promise<unknown>;
}

export function dotcmsAdapter(config: ApiAdapterConfig): DotCMSAdapter {
    const adapter = createApiAdapter(config);
    // Delegate the direct path to the adapter's own `request` method (which calls requestCore
    // with auth bound) — don't rebuild the request context the adapter already holds.
    const request = adapter.methods.get('request')?.execute;
    return {
        adapter,
        request: (options: RequestOptions): Promise<unknown> => Promise.resolve(request?.(options))
    };
}
