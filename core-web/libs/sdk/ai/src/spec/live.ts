import { normalizeApiPrefix, transformSpec } from './transform';

import type { OpenApiSpec } from '../runtime-core';

/** Where a dotCMS instance serves its OpenAPI document, generated at run time. */
export const LIVE_SPEC_PATH = '/api/openapi.json';

/**
 * The running instance's API spec, filtered by the same rules as the bundled one: read
 * `/api/openapi.json` through `fetchJson`, give every path its `/api` prefix, keep only the
 * whitelisted endpoints and the schemas they reference.
 *
 * `fetchJson` is the host's: it gets the path, does the request (a browser page uses its
 * session cookie) and resolves to the parsed JSON, or rejects. A failure is passed on rather
 * than turned into an empty spec, so the caller can tell "could not read" from "nothing there".
 * Nothing is cached here; pass the result to `searchTool(connection, { spec })` through a
 * resolver that caches it.
 *
 * ```ts
 * const spec = () => (cached ??= loadLiveSpec((path) => fetch(path).then((r) => r.json())));
 * const tools = { search: searchTool(dotcms, { spec }), execute: executeTool(dotcms, { allow: whitelistPolicy }) };
 * ```
 */
export async function loadLiveSpec(
    fetchJson: (path: string) => Promise<unknown>
): Promise<OpenApiSpec> {
    const raw = await fetchJson(LIVE_SPEC_PATH);

    if (!raw || typeof raw !== 'object') {
        throw new Error(`${LIVE_SPEC_PATH} did not return a JSON object`);
    }

    return transformSpec(normalizeApiPrefix(raw as Record<string, unknown>)).spec;
}
