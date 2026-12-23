import { vi } from 'vitest';

import { searchTool } from './search';

import { dotcmsConnection as browserConnection } from '../../browser';
import { createRuntime } from '../../runtime';
import { createWorkerSandbox } from '../../sandbox/factory';
import { dotcmsConnection, type DotCMSConnection } from '../toolkit/connection';

import type { CodeToolResult } from '../toolkit/results';
import type { AssetToolOptions, ExecuteToolOptions } from '../toolkit/types';

/** Build a minimal JSON Response stub. */
function jsonResponse(body: unknown): Response {
    return {
        ok: true,
        status: 200,
        statusText: 'OK',
        headers: {
            get: (n: string) => (n.toLowerCase() === 'content-type' ? 'application/json' : null)
        },
        json: async () => body,
        text: async () => JSON.stringify(body)
    } as unknown as Response;
}

const URL_ = 'https://demo.dotcms.com';
const DOTCMS = dotcmsConnection({ url: URL_, token: 'tok' });
const LIVE = { openapi: '3.0.1', paths: { '/api/v1/only-here': { get: {} } }, components: {} };
const LIST_PATHS = 'return Object.keys(spec.paths)';

/** The text of a search result, failing the test if the tool failed. */
function text(result: unknown): string {
    return (result as CodeToolResult).result;
}

describe('search with a spec supplied at run time', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    it('explores the spec it was given instead of the bundled one', async () => {
        const result = await searchTool(DOTCMS, { spec: LIVE }).execute({ code: LIST_PATHS });

        expect(text(result)).toContain('/api/v1/only-here');
        expect(text(result)).not.toContain('/api/v1/contenttype');
    });

    it('reads a spec resolver on every call, so the host decides what to cache', async () => {
        const spec = vi.fn().mockResolvedValue(LIVE);
        const tool = searchTool(DOTCMS, { spec });

        await tool.execute({ code: LIST_PATHS });
        const result = await tool.execute({ code: LIST_PATHS });

        expect(spec).toHaveBeenCalledTimes(2);
        expect(text(result)).toContain('/api/v1/only-here');
    });

    it('still uses the bundled spec on Node when given none', async () => {
        const result = await searchTool(DOTCMS).execute({ code: LIST_PATHS });

        expect(text(result)).toContain('/api/v1/contenttype');
    });

    it('says the spec is unavailable when the one supplied is empty', async () => {
        const result = await searchTool(DOTCMS, { spec: {} }).execute({ code: LIST_PATHS });

        expect(text(result)).toMatch(/spec is not available/);
    });

    it('says the spec is unavailable on a platform with no bundled spec and none supplied', async () => {
        const connection = browserConnection(
            { url: URL_, auth: 'session' },
            { createSandbox: createWorkerSandbox }
        );

        const result = await searchTool(connection).execute({ code: LIST_PATHS });

        expect(text(result)).toMatch(/spec is not available/);
    });

    it('lets the runtime take the spec directly', async () => {
        const dotcms = createRuntime({ url: URL_, token: 'tok', spec: LIVE });

        const result = await dotcms.run(LIST_PATHS);

        expect(result).toMatchObject({ success: true, value: ['/api/v1/only-here'] });
    });

    it('still fits a host that hands every tool factory one shared options object', () => {
        // The MCP server registers each factory as (connection, ExecuteToolOptions &
        // AssetToolOptions) => tool. An options type sharing no property with that would fail
        // TypeScript's weak-type check there; this line fails the type check here first.
        const factory: (
            connection: DotCMSConnection,
            options: ExecuteToolOptions & AssetToolOptions
        ) => unknown = searchTool;

        expect(factory).toBe(searchTool);
    });
});
