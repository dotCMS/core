import { vi } from 'vitest';

import { createRuntime } from './runtime';
import { PolicyError } from './sandbox/errors';
import { executeTool } from './tools/definitions/execute';
import { dotcmsConnection } from './tools/toolkit/connection';

import type { CodeToolResult } from './tools/toolkit/results';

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
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

/** A host that answers every read at once and takes `ms` to approve each write. */
const slowWrites =
    (ms: number) =>
    async ({ method }: { method: string }): Promise<boolean> => {
        if (method !== 'GET') {
            await sleep(ms);
        }

        return true;
    };

const WRITE = "await api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'x' }] });";

describe('beforeRequest', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    /** Every `METHOD path` fetch was asked for. */
    function fetched(): string[] {
        return fetchMock.mock.calls.map(
            ([url, init]) => `${(init as RequestInit).method} ${new URL(String(url)).pathname}`
        );
    }

    it('is asked after the policy, with the method and the resolved path', async () => {
        const beforeRequest = vi.fn().mockResolvedValue(true);
        const dotcms = createRuntime({ url: URL_, token: 't', allow: ['/api/v2'], beforeRequest });

        await dotcms.request({ method: 'post', path: '/api/v2/x/../tags', body: {} });

        expect(beforeRequest).toHaveBeenCalledWith({ method: 'POST', path: '/api/v2/tags' });
        expect(fetched()).toEqual(['POST /api/v2/tags']);
    });

    it('is never asked about a request the policy already refused', async () => {
        const beforeRequest = vi.fn().mockResolvedValue(true);
        const dotcms = createRuntime({ url: URL_, token: 't', allow: ['/api/v2'], beforeRequest });

        await expect(dotcms.request({ path: '/api/v1/site' })).rejects.toBeInstanceOf(PolicyError);
        expect(beforeRequest).not.toHaveBeenCalled();
    });

    it('fails a denied request with a PolicyError, before it is sent', async () => {
        const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest: () => false });

        const error = await dotcms
            .request({ method: 'DELETE', path: '/api/v2/tags/abc' })
            .catch((e: unknown) => e);

        expect(error).toBeInstanceOf(PolicyError);
        expect((error as Error).message).toMatch(/DELETE \/api\/v2\/tags\/abc was denied/);
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('leaves to the host which requests need a person: here only writes ask', async () => {
        const ask = vi.fn().mockResolvedValue(true);
        const dotcms = createRuntime({
            url: URL_,
            token: 't',
            beforeRequest: ({ method }) => method === 'GET' || ask()
        });

        await dotcms.request({ path: '/api/v2/tags' });
        expect(ask).not.toHaveBeenCalled();

        await dotcms.request({ method: 'PUT', path: '/api/v2/tags/abc', body: {} });
        expect(ask).toHaveBeenCalledTimes(1);
    });

    it('reaches code in the sandbox as a POLICY error it can read', async () => {
        const dotcms = createRuntime({
            url: URL_,
            token: 't',
            beforeRequest: ({ method }) => method === 'GET'
        });

        const result = await dotcms.run(
            `try { ${WRITE} return 'sent'; } catch (e) { return e.code + ': ' + e.message; }`
        );

        expect(result.value).toMatch(/^POLICY: .*was denied/);
        expect(fetched()).not.toContain('POST /api/v2/tags');
    });

    it('does not count time spent waiting for approval against the sandbox timeout', async () => {
        const beforeRequest = vi.fn(slowWrites(800));
        const dotcms = createRuntime({ url: URL_, token: 't', timeout: 300, beforeRequest });

        const result = await dotcms.run(`${WRITE} return 'done';`);

        expect(beforeRequest).toHaveBeenCalledWith({ method: 'POST', path: '/api/v2/tags' });
        expect(result).toMatchObject({ success: true, value: 'done' });
        expect(fetched()).toContain('POST /api/v2/tags');
    });

    it('starts the clock again once the person has answered', async () => {
        const beforeRequest = vi.fn(slowWrites(500));
        const dotcms = createRuntime({ url: URL_, token: 't', timeout: 300, beforeRequest });

        const startedAt = Date.now();
        const result = await dotcms.run(
            `${WRITE} await new Promise((r) => setTimeout(r, 2000)); return 'late';`
        );

        expect(beforeRequest).toHaveBeenCalledWith({ method: 'POST', path: '/api/v2/tags' });
        expect(result.success).toBe(false);
        expect(result.error?.code).toBe('TIMEOUT');
        // 500 ms held, then the rest of the 300 ms budget: well short of the 2 s sleep.
        expect(Date.now() - startedAt).toBeLessThan(1500);
    });
});

describe('beforeRequest on a tool connection', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    it('is asked about the requests execute makes, and a denial stops them', async () => {
        const beforeRequest = vi.fn(({ method }: { method: string }) => method === 'GET');
        const tool = executeTool(dotcmsConnection({ url: URL_, token: 't', beforeRequest }));

        const result = await tool.execute({
            code: `try { ${WRITE} return 'sent'; } catch (e) { return e.code; }`
        });

        expect(beforeRequest).toHaveBeenCalledWith({ method: 'POST', path: '/api/v2/tags' });
        expect((result as CodeToolResult).result).toContain('POLICY');
        expect(fetchMock.mock.calls.map(([, init]) => (init as RequestInit).method)).not.toContain(
            'POST'
        );
    });
});

describe('cancelling a run', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    const LONG = "await new Promise((r) => setTimeout(r, 5000)); return 'finished';";

    it('stops the sandbox when the caller’s signal aborts', async () => {
        const dotcms = createRuntime({ url: URL_, token: 't', timeout: 10_000 });
        const controller = new AbortController();
        setTimeout(() => controller.abort(), 100);

        const startedAt = Date.now();
        const result = await dotcms.run(LONG, { signal: controller.signal });

        expect(result.success).toBe(false);
        expect(result.error?.code).toBe('ABORT');
        expect(Date.now() - startedAt).toBeLessThan(2000);
    });

    it('stops execute when the agent loop aborts the tool call', async () => {
        const tool = executeTool(dotcmsConnection({ url: URL_, token: 't' }));
        const controller = new AbortController();
        setTimeout(() => controller.abort(), 100);

        const result = await tool.execute({ code: LONG }, { abortSignal: controller.signal });

        expect((result as CodeToolResult).result).toMatch(/AbortError: Execution was cancelled/);
    });
});
