import { vi } from 'vitest';

import { executeTool } from './execute';

import { whitelistPolicy } from '../../spec/whitelist';
import { dotcmsConnection } from '../toolkit/connection';

import type { CodeToolResult } from '../toolkit/results';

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

describe('execute bounded by the whitelist', () => {
    const fetchMock = vi.fn();
    const tool = executeTool(dotcmsConnection({ url: 'https://demo.dotcms.com', token: 'tok' }), {
        allow: whitelistPolicy
    });

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    /** Every path fetch was asked for. */
    function fetched(): string[] {
        return fetchMock.mock.calls.map(([url]) => new URL(String(url)).pathname);
    }

    it.each([
        ['an unlisted prefix', '/api/v1/apps'],
        ['an excluded pattern', '/api/v1/workflow/tasks/123'],
        ['an excluded path with a trailing slash', '/api/v1/users/loginas/'],
        ['an excluded path with a doubled slash', '/api/v1/users//loginAsData'],
        ['an excluded path with an encoded letter', '/api/v1/users/login%61s'],
        ['an excluded path with a matrix parameter', '/api/v1/categories/_export;x=y']
    ])('refuses %s before any request leaves', async (_label, path) => {
        const result = await tool.execute({
            code: `return await api.request({ method: 'POST', path: '${path}', body: {} })`
        });

        expect((result as CodeToolResult).result).toMatch(/PolicyError: .*outside the endpoints/);
        expect(fetched()).not.toContain(path);
        // The context prefetch GETs a few allowed paths; the refused POST never goes out.
        expect(fetchMock.mock.calls.filter(([, init]) => init?.method === 'POST')).toEqual([]);
    });

    it('lets a whitelisted call through', async () => {
        await tool.execute({ code: "return await api.request({ path: '/api/v2/tags' })" });

        expect(fetched()).toContain('/api/v2/tags');
    });

    it('sends the path it checked: a trailing slash it allowed is sent as written', async () => {
        await tool.execute({ code: "return await api.request({ path: '/api/v2/tags/' })" });

        expect(fetched()).toContain('/api/v2/tags/');
        expect(fetched()).not.toContain('/api/v2/tags');
    });
});
