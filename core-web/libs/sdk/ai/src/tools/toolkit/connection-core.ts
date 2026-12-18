import { ConfigurationError } from './tool-runtime';

import type { RequestBudget } from '../../adapter/request-budget';
import type { DotCMSAuth, RequestApproval, RequestCallEvent } from '../../adapter/request-engine';
import type { RuntimePlatform } from '../../runtime-core';

/**
 * A value given as-is, or a resolver read on every tool call — for tokens that rotate, come
 * from a secrets manager, or are read lazily from a host's own configuration. A resolver may
 * return `undefined` (e.g. an unset environment variable); the call then fails with a readable
 * `CONFIGURATION` failure instead of the host crashing.
 */
export type Resolvable<T> = T | (() => T | undefined | Promise<T | undefined>);

/** Who is calling which dotCMS instance — everything a tool needs that is not about the tool. */
export interface DotCMSConnectionConfig {
    /** dotCMS instance URL. */
    url: Resolvable<string>;
    /**
     * dotCMS API token. Injected host-side — it never reaches the model or the sandbox.
     * Required unless `auth` is `'session'`.
     */
    token?: Resolvable<string>;
    /**
     * How the tools' requests authenticate: `'token'` (default), or `'session'` for a page
     * served by dotCMS, where the browser's session cookie is the credential and no token
     * exists at all.
     */
    auth?: DotCMSAuth;
    /**
     * Asked about each request a tool's code makes, after the tool's `allow` let it through and
     * before it is sent; `false` fails it as denied by the user. For a person in the loop: a
     * page resolves reads at once and asks the user about writes. The sandbox's timeout is
     * paused while it is pending.
     */
    beforeRequest?: RequestApproval;
    /**
     * Caps the requests the code tools' code makes, per tool call and per turn: one budget for
     * the conversation, whose `startTurn()` the host calls for each user message. Absent: no
     * cap. See `createRequestBudget`.
     */
    budget?: RequestBudget;
    /** Observability hook fired around each request (token and sensitive bodies are never passed). */
    onCall?: (event: RequestCallEvent) => void;
    /** Called when loading instance context (sites, content types, …) fails. */
    onContextError?: (label: string, error: unknown) => void;
    /**
     * Called when a `url` / `token` resolver throws — the host's view of the failure. The model
     * is only told the connection could not be resolved: a resolver's own error (a secrets
     * manager's message) can carry paths, key names or identifiers, so its detail comes here.
     */
    onResolveError?: (field: 'url' | 'token', error: unknown) => void;
}

/**
 * A dotCMS connection: created once, handed to every tool. Holds no state and makes no request
 * — so a host serving many users creates one per session, each with that user's token.
 */
export interface DotCMSConnection {
    readonly __dotcmsConnection: true;
    readonly config: Readonly<DotCMSConnectionConfig>;
    /**
     * Where the tools' code runs and what the environment offers. Set by the entry point's
     * `dotcmsConnection`: Node's from `@dotcms/ai/tools`, the page's from `@dotcms/ai/browser`.
     */
    readonly platform: RuntimePlatform;
}

/**
 * A connection on `platform`. Each entry point's `dotcmsConnection` is this with its own
 * platform, so the tools themselves never import an environment's code.
 */
export function createConnection(
    config: DotCMSConnectionConfig,
    platform: RuntimePlatform
): DotCMSConnection {
    return Object.freeze({
        __dotcmsConnection: true as const,
        config: Object.freeze({ ...config }),
        platform
    });
}

/** Whether `value` came from {@link dotcmsConnection}. */
export function isDotCMSConnection(value: unknown): value is DotCMSConnection {
    return (
        typeof value === 'object' &&
        value !== null &&
        (value as { __dotcmsConnection?: unknown }).__dotcmsConnection === true
    );
}

async function resolveValue(
    field: 'url' | 'token',
    value: Resolvable<string> | undefined,
    config: DotCMSConnectionConfig
): Promise<string> {
    if (typeof value !== 'function') {
        return value ?? '';
    }

    try {
        return (await value()) ?? '';
    } catch (error) {
        // The host's resolver failed (a secrets manager down, say). That is the host's problem,
        // not the call's — reported as CONFIGURATION. The resolver's own error reaches the host
        // only through `onResolveError`, never the message the model reads. (`cause` below
        // stays inside the toolkit: the ToolFailure the tool returns does not carry it.)
        try {
            config.onResolveError?.(field, error);
        } catch {
            // A throwing hook must not turn a readable CONFIGURATION failure into something else.
        }
        throw new ConfigurationError(
            `The dotCMS connection could not resolve its ${field}. The reason is withheld from ` +
                `the tool result; whoever runs this server or agent can see it through the ` +
                `connection's onResolveError hook. This is not a problem with the call and no ` +
                `argument can fix it — report it and stop; do not look for credentials.`,
            { cause: error }
        );
    }
}

/**
 * The URL and token for one call. Throws `ConfigurationError` when the tool was given no
 * connection at all (a JavaScript caller, or a cast) or a resolver failed; an EMPTY value is
 * left to `createToolRuntime`, which reports it the same way.
 */
export async function resolveConnection(connection: unknown): Promise<{
    url: string;
    token: string;
    config: DotCMSConnectionConfig;
    platform: RuntimePlatform;
}> {
    if (!isDotCMSConnection(connection)) {
        throw new ConfigurationError(
            'The dotCMS tools are not configured: the tool was created without a dotCMS ' +
                'connection. Whoever builds the tools passes one — searchTool(dotcmsConnection({ ' +
                'url, token })). This is not a problem with the call and no argument can fix it ' +
                '— report it and stop; do not look for credentials.'
        );
    }

    const [url, token] = await Promise.all([
        resolveValue('url', connection.config.url, connection.config),
        // A session connection has no token to resolve: the cookie authenticates.
        connection.config.auth === 'session'
            ? Promise.resolve('')
            : resolveValue('token', connection.config.token, connection.config)
    ]);

    return { url, token, config: connection.config, platform: connection.platform };
}
