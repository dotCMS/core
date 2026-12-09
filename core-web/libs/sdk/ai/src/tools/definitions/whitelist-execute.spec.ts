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
        ['an excluded pattern', '/api/v1/workflow/tasks/123']
    ])('refuses %s before any request leaves', async (_label, path) => {
        const result = await tool.execute({
            code: `return await api.request({ method: 'POST', path: '${path}', body: {} })`
        });

        expect((result as CodeToolResult).result).toMatch(/PolicyError: .*outside the endpoints/);
        expect(fetched()).not.toContain(path);
    });

    it('lets a whitelisted call through', async () => {
        await tool.execute({ code: "return await api.request({ path: '/api/v2/tags' })" });

        expect(fetched()).toContain('/api/v2/tags');
    });
});
