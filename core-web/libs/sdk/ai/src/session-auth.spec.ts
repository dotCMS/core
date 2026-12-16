import { vi } from 'vitest';

import { createApiAdapter } from './adapter/http-client';
import { createRuntime } from './runtime';
import { executeTool } from './tools/definitions/execute';
import { dotcmsConnection } from './tools/toolkit/connection';
import { isToolFailure } from './tools/toolkit/tool-runtime';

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

describe('session auth', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    /** The headers and init of the n-th request fetch saw. */
    function init(n = 0): RequestInit & { headers: Record<string, string> } {
        return fetchMock.mock.calls[n][1];
    }

    it('sends no Authorization or Origin header and lets the browser attach the cookie', async () => {
        const dotcms = createRuntime({ url: URL_, auth: 'session' });

        await dotcms.request({ path: '/api/v1/site' });

        expect(init().headers).not.toHaveProperty('Authorization');
        expect(init().headers).not.toHaveProperty('Origin');
        expect(init().credentials).toBe('same-origin');
    });

    it('keeps a caller-supplied Authorization header out in session mode', async () => {
        const dotcms = createRuntime({ url: URL_, auth: 'session' });

        await dotcms.request({ path: '/api/v1/site', headers: { Authorization: 'Bearer x' } });

        expect(init().headers).not.toHaveProperty('Authorization');
    });

    it('sends the session the same way from code run in the sandbox', async () => {
        const dotcms = createRuntime({ url: URL_, auth: 'session' });

        const result = await dotcms.run(
            "return await api.request({ method: 'GET', path: '/api/v1/site' })"
        );

        expect(result.success).toBe(true);
        const calls = fetchMock.mock.calls.map(([, request]) => request as RequestInit);
        expect(calls.length).toBeGreaterThan(0);
        for (const request of calls) {
            expect(request.headers).not.toHaveProperty('Authorization');
            expect(request.credentials).toBe('same-origin');
        }
    });

    it('leaves bearer mode as it was: token and Origin sent, no credentials mode', async () => {
        const dotcms = createRuntime({ url: URL_, token: 'tok' });

        await dotcms.request({ path: '/api/v1/site' });

        expect(init().headers['Authorization']).toBe('Bearer tok');
        expect(init().headers['Origin']).toBe(URL_);
        expect(init().credentials).toBeUndefined();
    });

    it('still refuses bearer mode without a token', () => {
        expect(() => createRuntime({ url: URL_, token: '' })).toThrow(/token/);
        expect(() => createRuntime({ url: URL_ })).toThrow(/token/);
        expect(() => createApiAdapter({ dotcmsUrl: URL_, authToken: '' })).toThrow(/authToken/);
    });

    it('needs no token for the adapter in session mode', () => {
        expect(() => createApiAdapter({ dotcmsUrl: URL_, auth: 'session' })).not.toThrow();
    });

    it('runs a tool on a session connection without a token', async () => {
        const tool = executeTool(dotcmsConnection({ url: URL_, auth: 'session' }));

        const result = await tool.execute({
            code: "return await api.request({ path: '/api/v1/site' })"
        });

        expect(isToolFailure(result)).toBe(false);
        expect(init().headers).not.toHaveProperty('Authorization');
    });
});
