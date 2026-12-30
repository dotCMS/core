import {
    AbortError,
    HttpError,
    NetworkError,
    PolicyError,
    RuntimeError,
    TimeoutError,
    ValidationError,
    isDotCMSError
} from '../sandbox/errors';

/** Whether `err` is fetch's abort rejection (a DOMException named "AbortError"). */
function isAbortError(err: unknown): boolean {
    return !!err && typeof err === 'object' && (err as { name?: string }).name === 'AbortError';
}

/**
 * The single shared request core, free of any Node-only import so a browser bundle can use it.
 *
 * "One adapter, one auth path, one allow-list" is only true if BOTH verbs of the runtime
 * route through one function that owns *all* of: path/method validation, the policy check,
 * auth injection, `fetch`, response decoding (incl. the binary envelope), the error model,
 * and abort/timeout. `runtime.request()` calls it directly; the sandbox's `api.request` is a
 * thin worker→host bridge to this same function. Neither verb may add behavior the other
 * lacks — that is the contract, not an aspiration.
 *
 * What differs by environment comes in through {@link RequestCoreContext}: downloading a
 * `url` file field needs Node's network stack, so the Node entry points pass
 * `fetchRemoteFile` (see `request-core.ts`) and a browser host passes nothing.
 */

interface FileFieldDescriptor {
    name: string; // filename, e.g. "logo.png"
    type: string; // MIME type, e.g. "image/png"
    data?: string; // base64-encoded content (exactly one of data, url, blob)
    url?: string; // URL to fetch content from
    // Content as a Blob, sent without copying it first: a file-backed one
    // (`fs.openAsBlob`) stays on disk until `fetch` reads it.
    blob?: Blob;
}

/** What a response-body sink is told about the body it receives. */
export interface ResponseBodyInfo {
    contentType: string;
    /** From `Content-Length`, when the server sent one. */
    contentLength?: number;
}

type FormDataFieldValue = string | FileFieldDescriptor;

export interface RequestOptions {
    method?: string;
    path: string;
    query?: Record<string, string | number | boolean>;
    body?: unknown;
    formData?: Record<string, FormDataFieldValue>;
    headers?: Record<string, string>;
    // How to decode the response body. Defaults to content-type auto-detection:
    // JSON content types are parsed; textual types come back as strings; everything
    // else (images, fonts, etc.) comes back as a base64 binary envelope so the bytes
    // survive the JSON.stringify boundary in the consuming sandbox. Set 'base64' to
    // force the binary path regardless of the declared content-type.
    responseType?: 'auto' | 'base64';
    // Host only (a function cannot be posted out of the sandbox worker): stream a
    // successful response's body to this sink instead of decoding it, and resolve to what
    // the sink returns. The request's signal and deadline cover the sink until it settles.
    // Error responses are thrown as `HttpError` and never reach it.
    onBody?: (body: ReadableStream<Uint8Array>, info: ResponseBodyInfo) => Promise<unknown>;
}

/**
 * A policy hook consulted before a request reaches the wire. Return `false` (or throw) to
 * reject. The single place a caller-owned allow-list plugs in — both verbs honor it because
 * both flow through `requestCore`.
 *
 * `path` is the RESOLVED path — dot-segments, encoded dots and backslashes already collapsed
 * the way the URL that is sent will collapse them — so a policy never has to defend against
 * `/allowed/../elsewhere` itself.
 */
export type RequestPolicy = (req: { method: string; path: string }) => boolean | void;

/**
 * One multipart field, as an approval sees it: a text field's value, or a description of a file
 * field. A file is described, never carried: its name, MIME type, and its size when that is
 * known before anything is downloaded, or the `url` it would be downloaded from.
 */
export type MultipartFieldPreview =
    | string
    | { file: string; type: string; size?: number; url?: string };

/**
 * The body a request will send, as an approval sees it.
 *
 * - `json`: the JSON that goes out, parsed back, so it is exactly what is sent (a `Date` is
 *   already its ISO string, an `undefined` property is already gone).
 * - `multipart`: each form field by name, with files described rather than included.
 */
export type RequestBodyPreview =
    | { type: 'json'; value: unknown }
    | { type: 'multipart'; fields: Record<string, MultipartFieldPreview> };

/** A request waiting for {@link RequestApproval}: what will be sent, after the core's normalisation. */
export interface RequestToApprove {
    method: string;
    /** The resolved path, as for {@link RequestPolicy}. Any query string is in `query`. */
    path: string;
    /**
     * The query parameters that will be sent, every value already a string, from the path's
     * own query string and the request's `query` together. A name given more than once maps to
     * all its values. Absent when there are none.
     */
    query?: Record<string, string | string[]>;
    /** The body that will be sent. Absent when none is, which includes every GET and HEAD. */
    body?: RequestBodyPreview;
}

/**
 * The host's say on each request the policy let through, asked just before it is sent: resolve
 * `true` to send it, `false` to fail it with a `PolicyError` saying it was denied. For a person
 * in the loop: a browser agent resolves reads at once and shows writes to the user for
 * Allow / Deny, with what they would send. Which requests need a person is the host's choice;
 * the core asks about all.
 *
 * `path` is resolved, as for {@link RequestPolicy}. While a `run(code)` waits on it, the
 * sandbox's timeout is paused, so a person taking their time does not time the code out.
 *
 * Inside `run(code)` it also gets the run's `signal`, which aborts when the run ends (the code
 * returned without waiting for the request, or failed on another one, or timed out). Nobody
 * waits for the answer after that, and the request is not sent whatever it is: a host showing
 * the request to a person takes it away then. A direct `request()` passes no signal.
 */
export type RequestApproval = (
    req: RequestToApprove,
    options?: RequestApprovalOptions
) => boolean | Promise<boolean>;

/** What {@link RequestApproval} is told besides the request. */
export interface RequestApprovalOptions {
    /** Aborts when the `run(code)` that made the request ends. */
    signal?: AbortSignal;
}

/**
 * Counts one request against a budget, before the policy sees it; throws (a `PolicyError`) to
 * refuse it. See `request-budget.ts`.
 */
export type RequestMeter = (req: { method: string; path: string }) => void;

/**
 * Normalize an `allow` setting into the policy the request core consults: a list of paths
 * (a request is allowed when its resolved path IS one of them or lies UNDER one), or a
 * predicate used as-is. The one place that meaning is defined, so every caller that accepts
 * `allow` reads it the same way.
 *
 * Matching is by whole segment, never by raw `startsWith`: `/api/v1/content` allows
 * `/api/v1/content` and `/api/v1/content/abc`, but not `/api/v1/contenttype`. As a string
 * prefix it allowed every endpoint whose name happened to begin the same way. A trailing
 * slash on an entry changes nothing: `/api/v1/page/` and `/api/v1/page` mean the same, and
 * `'/'` is the explicit way to allow every path.
 *
 * An entry that is not a path (`''`, blank, relative, protocol-relative) throws a
 * `ValidationError` here, when the runtime or tool is created. This is a security boundary,
 * so a malformed entry must fail closed and loudly: `''` used to match every path, so a typo or
 * an unset variable silently opened the whole API.
 */
export function toRequestPolicy(
    allow: string[] | RequestPolicy | undefined
): RequestPolicy | undefined {
    if (!allow) return undefined;
    if (typeof allow === 'function') return allow;
    const invalid = allow.find(
        (entry) => typeof entry !== 'string' || !entry.startsWith('/') || entry.startsWith('//')
    );
    if (invalid !== undefined) {
        throw new ValidationError(
            `\`allow\` entry ${JSON.stringify(invalid)} is not a path. Every entry must be an ` +
                `absolute API path such as "/api/v1/content"; use "/" to allow every path.`
        );
    }
    return ({ path }) => allow.some((entry) => isPathWithin(path, entry));
}

/**
 * Whether `path` is `base` or lies under it, matched by whole segment: `/api/v1/content`
 * covers `/api/v1/content` and `/api/v1/content/abc`, never `/api/v1/contenttype`. A trailing
 * slash on `base` changes nothing, and `'/'` covers every path. The one segment rule both
 * `allow` lists and the spec whitelist (`isWhitelistedPath`) use.
 */
export function isPathWithin(path: string, base: string): boolean {
    const root = base.replace(/\/+$/, '');
    return path === root || path.startsWith(`${root}/`);
}

/** What a remote-file fetcher is asked for: the MIME type to label it with, a size cap, a signal. */
export interface RemoteFileRequest {
    type: string;
    maxBytes: number;
    signal: AbortSignal;
}

/**
 * Downloads the content of a `url` file field. The Node entry points supply one that refuses
 * private addresses (`remote-file.ts`); without one, a `url` field fails with a
 * `ValidationError` before anything is sent.
 */
export type RemoteFileFetcher = (url: string, request: RemoteFileRequest) => Promise<Blob>;

/**
 * How requests prove who is calling.
 *
 * - `'token'` (the default): `Authorization: Bearer <token>`, set host-side on every request.
 * - `'session'`: no `Authorization` header at all; `fetch` runs with
 *   `credentials: 'same-origin'`, so a browser page served by dotCMS sends its session cookie.
 *   No `Origin` header is set either, since a browser forbids it and sets its own. Of the
 *   caller's `headers`, only {@link SESSION_HEADERS} go out; the rest are dropped and reported
 *   through `onNotice`.
 */
export type DotCMSAuth = 'token' | 'session';

/** Host-side context the request core needs. Auth lives here, never in the caller's code. */
export interface RequestCoreContext {
    baseUrl: string;
    /** The bearer token. Required unless `auth` is `'session'`. */
    authToken?: string;
    /** How requests authenticate. Default `'token'`. */
    auth?: DotCMSAuth;
    /** Downloads `url` file fields. Absent: such a field is refused. */
    fetchRemoteFile?: RemoteFileFetcher;
    /** Optional policy/allow-list consulted before every call. */
    policy?: RequestPolicy;
    /** Asked about each request the policy let through, before it is sent. */
    beforeRequest?: RequestApproval;
    /** Counts each request against a budget, before the policy; absent: no limit. */
    meter?: RequestMeter;
    /** Aborts the in-flight fetch when the surrounding execution (e.g. sandbox) is torn down. */
    signal?: AbortSignal;
    /** Observability hook — fired around each call with redacted metadata (never the token). */
    onCall?: (event: RequestCallEvent) => void;
    /**
     * Told what the caller's code should know about a request that still went out: today, the
     * headers a session request dropped. The runtime shows these to the code as `[WARN]` logs.
     */
    onNotice?: (message: string) => void;
}

export interface RequestCallEvent {
    method: string;
    path: string;
    status?: number;
    durationMs: number;
    ok: boolean;
    errorCode?: string;
}

function isFileDescriptor(value: unknown): value is FileFieldDescriptor {
    const obj = value as Partial<Record<keyof FileFieldDescriptor, unknown>>;
    return (
        typeof value === 'object' &&
        value !== null &&
        typeof obj.name === 'string' &&
        typeof obj.type === 'string' &&
        (typeof obj.data === 'string' || typeof obj.url === 'string' || obj.blob instanceof Blob)
    );
}

// Max size (bytes) for a remote file fetched via a `url` descriptor — guards
// against memory exhaustion from an attacker-controlled endpoint.
const MAX_REMOTE_FILE_BYTES = 25 * 1024 * 1024; // 25 MB
// Timeout (ms) for the remote fetch, so a slow/hanging URL cannot stall the host.
const REMOTE_FILE_FETCH_TIMEOUT_MS = 15000;

// Max size (bytes) for a binary response body returned as a base64 envelope.
// base64 inflates the payload ~33% and the whole thing flows through
// JSON.stringify in the consuming sandbox, so large assets can blow up memory
// and model context — cap it like the upload side already does.
const MAX_BINARY_RESPONSE_BYTES = 25 * 1024 * 1024; // 25 MB

/**
 * Tagged envelope returned for non-textual response bodies. The raw bytes are
 * base64-encoded so they survive the `JSON.stringify` serialization boundary in
 * the consuming sandbox intact — `response.text()` would corrupt any non-UTF-8 byte
 * into the U+FFFD replacement char. Consumers detect `__dotcmsBinary` and decode.
 */
export interface BinaryResponseEnvelope {
    __dotcmsBinary: true;
    contentType: string;
    base64: string;
    byteLength: number;
}

/**
 * Type guard for the binary response envelope. Consumers can use this to detect
 * a binary body and `Buffer.from(envelope.base64, 'base64')` to recover the bytes.
 */
export function isBinaryResponseEnvelope(value: unknown): value is BinaryResponseEnvelope {
    if (typeof value !== 'object' || value === null) {
        return false;
    }
    const obj = value as Partial<Record<keyof BinaryResponseEnvelope, unknown>>;
    return (
        obj.__dotcmsBinary === true &&
        typeof obj.base64 === 'string' &&
        typeof obj.contentType === 'string' &&
        typeof obj.byteLength === 'number'
    );
}

/**
 * Decide whether a content-type should be decoded as text. Everything that is
 * not JSON (handled separately) and not in this textual set is treated as
 * binary and returned as a base64 envelope.
 */
function isTextualContentType(contentType: string): boolean {
    const ct = contentType.toLowerCase();
    return (
        ct.startsWith('text/') ||
        ct.includes('application/xml') ||
        ct.includes('application/javascript') ||
        ct.includes('application/x-www-form-urlencoded') ||
        ct.includes('+json') ||
        ct.includes('+xml')
    );
}

/** Bytes per `String.fromCharCode` call when encoding without `Buffer`: under the argument limit. */
const BASE64_CHUNK = 0x8000;

/** The part of Node's `Buffer` the base64 helpers use; declared here so a page needs no Node types. */
interface NodeBufferLike {
    from(input: Uint8Array): { toString(encoding: 'base64'): string };
    from(input: string, encoding: 'base64'): Uint8Array;
}

/** Node's `Buffer`, when this runs where it exists. Looked up, never imported. */
function nodeBuffer(): NodeBufferLike | undefined {
    return (globalThis as { Buffer?: NodeBufferLike }).Buffer;
}

/** Base64 of `bytes`: `Buffer` where it exists (fast, and what Node always did), `btoa` elsewhere. */
function toBase64(bytes: Uint8Array): string {
    const buffer = nodeBuffer();
    if (buffer) {
        return buffer.from(bytes).toString('base64');
    }
    let binary = '';
    for (let i = 0; i < bytes.length; i += BASE64_CHUNK) {
        binary += String.fromCharCode(...bytes.subarray(i, i + BASE64_CHUNK));
    }

    return btoa(binary);
}

/** The bytes of a base64 string: `Buffer` where it exists, `atob` elsewhere. */
function fromBase64(base64: string): Uint8Array<ArrayBuffer> {
    const buffer = nodeBuffer();
    if (buffer) {
        return new Uint8Array(buffer.from(base64, 'base64'));
    }
    const binary = atob(base64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
        bytes[i] = binary.charCodeAt(i);
    }

    return bytes;
}

/**
 * Read a response body as a base64 binary envelope, enforcing the size cap.
 */
async function readBinaryResponse(
    response: Response,
    contentType: string
): Promise<BinaryResponseEnvelope> {
    // Reject early via Content-Length so we never buffer an oversized body into
    // memory. The header can be absent or lie, so the post-read check below stays
    // as the authoritative backstop.
    const declaredLength = Number(response.headers.get('content-length'));
    if (Number.isFinite(declaredLength) && declaredLength > MAX_BINARY_RESPONSE_BYTES) {
        throw new ValidationError(
            `Binary response (${declaredLength} bytes) exceeds the ${MAX_BINARY_RESPONSE_BYTES}-byte limit`
        );
    }
    const buffer = await response.arrayBuffer();
    if (buffer.byteLength > MAX_BINARY_RESPONSE_BYTES) {
        throw new ValidationError(
            `Binary response (${buffer.byteLength} bytes) exceeds the ${MAX_BINARY_RESPONSE_BYTES}-byte limit`
        );
    }
    return {
        __dotcmsBinary: true,
        contentType,
        base64: toBase64(new Uint8Array(buffer)),
        byteLength: buffer.byteLength
    };
}

async function resolveFileDescriptor(
    desc: FileFieldDescriptor,
    signal: AbortSignal | undefined,
    fetchRemoteFile: RemoteFileFetcher | undefined
): Promise<Blob> {
    if (desc.blob) {
        // `slice` re-labels without copying, so a disk-backed Blob stays on disk.
        return desc.blob.type ? desc.blob : desc.blob.slice(0, desc.blob.size, desc.type);
    }
    if (desc.data) {
        return new Blob([fromBase64(desc.data)], { type: desc.type });
    }
    if (desc.url && !fetchRemoteFile) {
        throw new ValidationError(
            `File field "${desc.name}" gives a url, and downloading a url is not available ` +
                `here. Send the content as "data" (base64) instead.`
        );
    }
    if (desc.url && fetchRemoteFile) {
        const controller = new AbortController();
        const timer = setTimeout(
            () =>
                controller.abort(
                    new TimeoutError(
                        `Download of "${desc.url}" timed out after ${REMOTE_FILE_FETCH_TIMEOUT_MS} ms`,
                        REMOTE_FILE_FETCH_TIMEOUT_MS
                    )
                ),
            REMOTE_FILE_FETCH_TIMEOUT_MS
        );
        // If the surrounding execution is aborted, or already was, also abort this nested
        // download, with the same reason.
        const onParentAbort = () => controller.abort(signal?.reason);
        signal?.addEventListener('abort', onParentAbort, { once: true });
        if (signal?.aborted) {
            onParentAbort();
        }
        try {
            return await fetchRemoteFile(desc.url, {
                type: desc.type,
                maxBytes: MAX_REMOTE_FILE_BYTES,
                signal: controller.signal
            });
        } finally {
            clearTimeout(timer);
            signal?.removeEventListener('abort', onParentAbort);
        }
    }
    throw new ValidationError(
        `File descriptor "${desc.name}" must have "data" (base64), "url" or "blob"`
    );
}

/**
 * The multipart body as an approval sees it: text fields as they are, files described by name,
 * type and size (or the url they would come from), never their bytes. Also the check that every
 * field is a string or a file descriptor, made before the request is put to anyone.
 */
function describeFormData(
    formData: Record<string, FormDataFieldValue>
): RequestBodyPreview & { type: 'multipart' } {
    const fields: Record<string, MultipartFieldPreview> = {};
    for (const [fieldName, fieldValue] of Object.entries(formData)) {
        if (typeof fieldValue === 'string') {
            fields[fieldName] = fieldValue;
        } else if (isFileDescriptor(fieldValue)) {
            fields[fieldName] = describeFile(fieldValue);
        } else {
            throw new ValidationError(
                `Invalid formData field "${fieldName}": must be a string or { name, type, data|url }`
            );
        }
    }

    return { type: 'multipart', fields };
}

/** A file field without its content: the size is known for `blob` and `data`, not for `url`. */
function describeFile(desc: FileFieldDescriptor): MultipartFieldPreview {
    const file = { file: desc.name, type: desc.type };
    if (desc.blob) {
        return { ...file, size: desc.blob.size };
    }
    if (desc.data) {
        return { ...file, size: base64ByteLength(desc.data) };
    }

    return { ...file, url: desc.url };
}

/** How many bytes a base64 string decodes to, without decoding it. Padding and noise are ignored. */
function base64ByteLength(base64: string): number {
    return Math.floor((base64.replace(/[^A-Za-z0-9+/_-]/g, '').length * 3) / 4);
}

/** The query parameters a URL will send, one entry per name; absent when there are none. */
function describeQuery(params: URLSearchParams): Record<string, string | string[]> | undefined {
    const query: Record<string, string | string[]> = {};
    for (const name of new Set(params.keys())) {
        const values = params.getAll(name);
        query[name] = values.length === 1 ? values[0] : values;
    }

    return Object.keys(query).length ? query : undefined;
}

/** What {@link RequestApproval} is asked about, with `query` and `body` only when they are sent. */
function toApprove(
    method: string,
    path: string,
    params: URLSearchParams,
    json: string | undefined,
    multipart: RequestBodyPreview | undefined
): RequestToApprove {
    const request: RequestToApprove = { method, path };
    const query = describeQuery(params);
    if (query) {
        request.query = query;
    }
    if (multipart) {
        request.body = multipart;
    } else if (json !== undefined) {
        request.body = { type: 'json', value: JSON.parse(json) };
    }

    return request;
}

/**
 * The headers a caller may set on a session request, by lower-cased name, each mapped to the
 * name it is sent under. A session request carries the user's cookie, and the approval card
 * does not show headers, so nothing else the code writes goes out with it: no `Authorization`,
 * no `Cookie`, no `X-Forwarded-*`, no custom header a filter or plugin might trust.
 */
export const SESSION_HEADERS: Readonly<Record<string, string>> = {
    accept: 'Accept',
    'content-type': 'Content-Type',
    'accept-language': 'Accept-Language',
    'if-match': 'If-Match',
    'if-none-match': 'If-None-Match'
};

/**
 * The caller's `headers` a session request sends, matched case-insensitively and renamed to
 * their usual case (so the multipart branch's `delete headers['Content-Type']` finds the
 * code's `content-type` too), and the names of the ones it drops.
 */
function sessionHeaders(headers: Record<string, string> | undefined): {
    kept: Record<string, string>;
    dropped: string[];
} {
    const kept: Record<string, string> = {};
    const dropped: string[] = [];
    for (const [name, value] of Object.entries(headers ?? {})) {
        const sentAs = SESSION_HEADERS[name.toLowerCase()];
        if (sentAs) {
            kept[sentAs] = value;
        } else {
            dropped.push(name);
        }
    }

    return { kept, dropped };
}

/** The body of a response that has none (`response.body` is null for a 204, say). */
function emptyBody(): ReadableStream<Uint8Array> {
    return new ReadableStream({ start: (controller) => controller.close() });
}

/**
 * Execute one authenticated request against dotCMS. This is the function both verbs share.
 * Auth is injected here, on the host side; the executing code never sees the token.
 */
export async function executeRequest(
    options: RequestOptions,
    ctx: RequestCoreContext
): Promise<unknown> {
    const startedAt = performance.now();
    const method = (options.method || 'GET').toUpperCase();
    const urlPath = options.path || '/';

    const emit = (status: number | undefined, ok: boolean, errorCode?: string) => {
        ctx.onCall?.({
            method,
            path: urlPath,
            status,
            ok,
            errorCode,
            durationMs: performance.now() - startedAt
        });
    };

    try {
        if (!ctx.baseUrl) {
            throw new RuntimeError('dotcmsUrl is required');
        }
        const session = ctx.auth === 'session';
        if (!session && !ctx.authToken) {
            throw new RuntimeError('authToken is required');
        }

        // Validate that the path is a relative path and cannot override the base URL.
        if (!urlPath.startsWith('/')) {
            throw new ValidationError("options.path must be a relative path starting with '/'");
        }
        // Explicitly reject protocol-relative URLs like "//attacker.example/path".
        if (urlPath.startsWith('//')) {
            throw new ValidationError('options.path must not be a protocol-relative URL');
        }
        // Reject values that look like they start with a URL scheme (e.g. "http:", "https:").
        if (/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(urlPath)) {
            throw new ValidationError('options.path must not be an absolute URL');
        }

        // Build the URL BEFORE the policy check, so the policy judges the path that will
        // actually be requested. `new URL` resolves dot-segments, percent-encoded dots and
        // backslashes: checked as a raw string, `/api/v1/content/../site/x` passed an
        // allow-list for `/api/v1/content` and then requested `/api/v1/site/x`.
        const url = new URL(urlPath, ctx.baseUrl);
        const resolvedPath = url.pathname;
        const described =
            resolvedPath === urlPath ? urlPath : `${urlPath} (resolves to ${resolvedPath})`;

        // The budget counts every request the code makes, before the policy judges it, so a
        // request the policy refuses or the user denies still uses up its share.
        ctx.meter?.({ method, path: resolvedPath });

        // Settle what will be sent before anyone is asked about it, so the approval is shown
        // exactly what goes out, and a request that could never be sent is never put to anyone.
        if (options.formData && options.body) {
            throw new ValidationError("Cannot specify both 'body' and 'formData'");
        }
        if (options.query) {
            for (const [key, value] of Object.entries(options.query)) {
                url.searchParams.set(key, String(value));
            }
        }
        const sendsBody = method !== 'GET' && method !== 'HEAD';
        const multipart =
            options.formData && sendsBody ? describeFormData(options.formData) : undefined;
        const json =
            !options.formData && options.body && sendsBody
                ? JSON.stringify(options.body)
                : undefined;

        // Policy / allow-list check — before anything touches the wire.
        if (ctx.policy) {
            let allowed: boolean | void;
            try {
                allowed = ctx.policy({ method, path: resolvedPath });
            } catch (err) {
                throw new PolicyError(
                    err instanceof Error ? err.message : String(err),
                    method,
                    resolvedPath
                );
            }
            if (allowed === false) {
                throw new PolicyError(
                    `Request ${method} ${described} rejected by policy`,
                    method,
                    resolvedPath
                );
            }
        }

        // The host's approval, after the policy so nothing it refused is ever put to a person.
        if (ctx.beforeRequest) {
            let approved: boolean;
            try {
                approved = await ctx.beforeRequest(
                    toApprove(method, resolvedPath, url.searchParams, json, multipart)
                );
            } catch (err) {
                throw new PolicyError(
                    `Request ${method} ${described} was not approved: ` +
                        (err instanceof Error ? err.message : String(err)),
                    method,
                    resolvedPath
                );
            }
            if (approved !== true) {
                throw new PolicyError(
                    `Request ${method} ${described} was denied by the user. Do not retry it; ` +
                        `tell the user it was not made.`,
                    method,
                    resolvedPath
                );
            }
        }

        // Already aborted before we even start?
        if (ctx.signal?.aborted) {
            throw new AbortError(`Request ${method} ${urlPath} was aborted before it started`);
        }

        // Build headers — auth token injected here, never in sandbox. In session mode the
        // cookie is the credential: only the caller's SESSION_HEADERS go out (no Authorization,
        // whatever its case), the browser sets Origin itself, and the code is told what was
        // dropped so it does not retry blindly.
        let headers: Record<string, string>;
        if (session) {
            const { kept, dropped } = sessionHeaders(options.headers);
            if (dropped.length > 0) {
                ctx.onNotice?.(
                    `${method} ${resolvedPath}: dropped the headers ${dropped.join(', ')}. A ` +
                        `session request sends only ${Object.values(SESSION_HEADERS).join(', ')} ` +
                        `from code; the request went without them.`
                );
            }
            headers = { Accept: 'application/json, */*;q=0.1', ...kept };
        } else {
            headers = {
                Accept: 'application/json, */*;q=0.1',
                Origin: new URL(ctx.baseUrl).origin,
                ...options.headers,
                Authorization: `Bearer ${ctx.authToken}` // always last — cannot be overridden
            };
        }

        const fetchOptions: RequestInit = session
            ? { method, headers, signal: ctx.signal, credentials: 'same-origin' }
            : { method, headers, signal: ctx.signal };

        if (options.formData && multipart) {
            // Every field was checked by `describeFormData`: a string or a file descriptor.
            const form = new FormData();
            for (const [fieldName, fieldValue] of Object.entries(options.formData)) {
                if (typeof fieldValue === 'string') {
                    form.append(fieldName, fieldValue);
                } else {
                    const blob = await resolveFileDescriptor(
                        fieldValue,
                        ctx.signal,
                        ctx.fetchRemoteFile
                    );
                    form.append(fieldName, blob, fieldValue.name);
                }
            }
            // Do NOT set Content-Type — fetch() auto-generates it with the multipart boundary.
            delete headers['Content-Type'];
            fetchOptions.body = form;
        } else if (json !== undefined) {
            headers['Content-Type'] = 'application/json';
            fetchOptions.body = json;
        }

        // Only `fetch()` itself is guarded here: anything it throws that is not an abort is a
        // network-level failure by definition (the fetch spec rejects with a TypeError), and
        // left raw it surfaced as an opaque "fetch failed" the model read as permanent.
        let response: Response;
        try {
            response = await fetch(url.toString(), fetchOptions);
        } catch (err) {
            if (isAbortError(err)) {
                throw err;
            }
            throw new NetworkError(method, urlPath, err);
        }

        const contentType = response.headers.get('content-type') || '';

        // On error, always read the body as text regardless of the declared
        // content-type — dotCMS errors come back as HTML/text and we want a
        // readable message, not a base64 envelope of the error page.
        if (!response.ok) {
            const errorBody = await response.text();
            throw new HttpError(response.status, response.statusText, errorBody);
        }

        const forceBinary = options.responseType === 'base64';

        let result: unknown;
        if (options.onBody) {
            // Awaited HERE, inside the request, so the caller's signal and deadline keep
            // covering the body until the sink has consumed it.
            const declared = response.headers.get('content-length');
            const declaredLength = declared === null ? NaN : Number(declared);
            result = await options.onBody(response.body ?? emptyBody(), {
                contentType,
                contentLength: Number.isFinite(declaredLength) ? declaredLength : undefined
            });
        } else if (!forceBinary && contentType.includes('application/json')) {
            result = await response.json();
        } else if (!forceBinary && isTextualContentType(contentType)) {
            result = await response.text();
        } else {
            // Non-JSON, non-textual (or explicitly requested): return a base64
            // envelope so the raw bytes survive JSON.stringify intact.
            result = await readBinaryResponse(response, contentType);
        }

        emit(response.status, true);
        return result;
    } catch (err) {
        // Normalize fetch's AbortError (a DOMException with name "AbortError") into our typed one;
        // the SDK's own errors (a download that timed out, for instance) pass through unchanged.
        if (isAbortError(err) && !isDotCMSError(err)) {
            const aborted = new AbortError(`Request ${method} ${urlPath} was aborted`);
            emit(undefined, false, aborted.code);
            throw aborted;
        }
        const code = (err as { code?: string }).code;
        const status = (err as HttpError).status;
        emit(typeof status === 'number' ? status : undefined, false, code);
        throw err;
    }
}
