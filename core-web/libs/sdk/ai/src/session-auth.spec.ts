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
        fetchMock.mockImplementation(async (url: string) =>
            jsonResponse(
                new URL(url).pathname === '/api/v2/tags'
                    ? { entity: [{ name: 'from-the-tool' }] }
                    : { entity: [] }
            )
        );
        const tool = executeTool(dotcmsConnection({ url: URL_, auth: 'session' }));

        const result = await tool.execute({
            code: "return await api.request({ path: '/api/v2/tags' })"
        });

        // A failed run also resolves, with its error as the result text: read the text.
        expect(isToolFailure(result)).toBe(false);
        expect((result as { result: string }).result).toContain('from-the-tool');
        // The tool's own request, not one of the instance-context reads made before it.
        const toolCall = fetchMock.mock.calls.find(
            ([url]) => new URL(String(url)).pathname === '/api/v2/tags'
        );
        expect(toolCall?.[1].headers).not.toHaveProperty('Authorization');
        expect(toolCall?.[1].credentials).toBe('same-origin');
    });

    describe('headers from the caller', () => {
        const HEADERS = {
            accept: 'text/plain',
            'content-type': 'application/json',
            'Accept-Language': 'es',
            'if-match': '"v1"',
            'IF-NONE-MATCH': '"v2"',
            'X-Custom': '1',
            Cookie: 'JSESSIONID=stolen',
            'X-Forwarded-For': '10.0.0.1',
            Origin: 'https://evil.example'
        };

        it('keeps only Accept, Content-Type, Accept-Language, If-Match and If-None-Match in session mode', async () => {
            const dotcms = createRuntime({ url: URL_, auth: 'session' });

            await dotcms.request({ path: '/api/v1/site', headers: HEADERS });

            expect(init().headers).toEqual({
                Accept: 'text/plain',
                'Content-Type': 'application/json',
                'Accept-Language': 'es',
                'If-Match': '"v1"',
                'If-None-Match': '"v2"'
            });
        });

        it('still sends the request, and tells the code which headers it dropped', async () => {
            const dotcms = createRuntime({ url: URL_, auth: 'session' });

            const result = await dotcms.run(
                "return await api.request({ path: '/api/v1/site', headers: { 'X-Custom': '1', Cookie: 'a=b', 'If-Match': '\"v1\"' } })"
            );

            expect(result.success).toBe(true);
            const sent = fetchMock.mock.calls
                .map(([url, request]) => ({ url: String(url), request: request as RequestInit }))
                .filter(({ request }) => (request.headers as Record<string, string>)['If-Match']);
            expect(sent).toHaveLength(1);
            expect(sent[0].request.headers).not.toHaveProperty('X-Custom');
            expect(sent[0].request.headers).not.toHaveProperty('Cookie');
            expect(result.logs.join('\n')).toMatch(
                /\[WARN\] GET \/api\/v1\/site: dropped the headers X-Custom, Cookie/
            );
        });

        it('says nothing when no header was dropped', async () => {
            const dotcms = createRuntime({ url: URL_, auth: 'session' });

            const result = await dotcms.run(
                "return await api.request({ path: '/api/v1/site', headers: { Accept: 'application/json' } })"
            );

            expect(result.logs).toEqual([]);
        });

        it('lets a multipart request set its own boundary even when the code sent content-type', async () => {
            const dotcms = createRuntime({ url: URL_, auth: 'session' });

            await dotcms.request({
                method: 'POST',
                path: '/api/v2/assets',
                headers: { 'content-type': 'multipart/form-data' },
                formData: { name: 'x' }
            });

            expect(Object.keys(init().headers).map((name) => name.toLowerCase())).not.toContain(
                'content-type'
            );
        });

        it('leaves token mode as it was: every caller header passes, Authorization is the token', async () => {
            const dotcms = createRuntime({ url: URL_, token: 'tok' });

            await dotcms.request({
                path: '/api/v1/site',
                headers: { ...HEADERS, Authorization: 'Bearer x' }
            });

            expect(init().headers).toEqual({
                Accept: 'application/json, */*;q=0.1',
                ...HEADERS,
                Authorization: 'Bearer tok'
            });
        });
    });
});
