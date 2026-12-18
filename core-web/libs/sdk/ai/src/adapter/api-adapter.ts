import {
    executeRequest,
    type DotCMSAuth,
    type RemoteFileFetcher,
    type RequestApproval,
    type RequestCallEvent,
    type RequestMeter,
    type RequestOptions,
    type RequestPolicy
} from './request-engine';

import type { Adapter, AdapterMethod } from '../sandbox/types';

export interface ApiAdapterConfig {
    dotcmsUrl: string;
    /** The bearer token. Required unless `auth` is `'session'`. */
    authToken?: string;
    /** How requests authenticate: a bearer token (default) or the page's session cookie. */
    auth?: DotCMSAuth;
    /** Optional policy/allow-list consulted before each request reaches the wire. */
    policy?: RequestPolicy;
    /** Asked about each request the policy let through; `false` fails it as denied. */
    beforeRequest?: RequestApproval;
    /** Counts each request against a budget before the policy; absent: no limit. */
    meter?: RequestMeter;
    /** Aborts in-flight requests when the surrounding execution (e.g. the sandbox) is torn down. */
    signal?: AbortSignal;
    /** Observability hook fired around each call (token/sensitive bodies never included). */
    onCall?: (event: RequestCallEvent) => void;
    /** Told what the calling code should know about a request that still went out. */
    onNotice?: (message: string) => void;
    /**
     * Downloads `url` file fields. `createApiAdapter` from `@dotcms/ai/adapter` defaults it to
     * the Node fetcher; without one, a `url` field is refused.
     */
    fetchRemoteFile?: RemoteFileFetcher;
}

/**
 * The "api" adapter over the environment-neutral request core: what `createApiAdapter`
 * builds, minus any Node default. `createApiAdapter` (`http-client.ts`) is this plus the Node
 * remote-file fetcher; the runtime core uses it with whatever its platform supplies.
 */
export function buildApiAdapter(config: ApiAdapterConfig): Adapter {
    if (!config.dotcmsUrl) {
        throw new Error('dotcmsUrl is required');
    }
    if (config.auth !== 'session' && !config.authToken) {
        throw new Error('authToken is required');
    }

    const requestMethod: AdapterMethod = {
        name: 'request',
        description: 'Make an authenticated HTTP request to the dotCMS API',
        parameters: [
            {
                name: 'options',
                type: 'object',
                description: 'Request options: { method, path, query, body, formData, headers }',
                required: true
            }
        ],
        execute(...args: unknown[]): Promise<unknown> {
            const options = (args[0] || {}) as RequestOptions;
            return executeRequest(options, {
                baseUrl: config.dotcmsUrl,
                authToken: config.authToken,
                auth: config.auth,
                policy: config.policy,
                beforeRequest: config.beforeRequest,
                meter: config.meter,
                signal: config.signal,
                onCall: config.onCall,
                onNotice: config.onNotice,
                fetchRemoteFile: config.fetchRemoteFile
            });
        }
    };

    return {
        name: 'api',
        description: 'Authenticated HTTP client for dotCMS REST API',
        version: '1.0.0',
        methods: new Map([['request', requestMethod]])
    };
}
