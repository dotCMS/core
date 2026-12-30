import { vi } from 'vitest';

import { createRuntime } from './runtime';
import { PolicyError, ValidationError } from './sandbox/errors';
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
/** What `beforeRequest` gets besides the request inside `run(code)`: the run's signal. */
const RUN_SIGNAL = { signal: expect.any(AbortSignal) };
/** The same write, started and not awaited: the code returns while it waits for approval. */
const UNAWAITED_WRITE =
    "api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'x' }] }).catch(() => undefined);";
/** What `beforeRequest` is shown for {@link WRITE}. */
const WRITE_REQUEST = {
    method: 'POST',
    path: '/api/v2/tags',
    body: { type: 'json', value: [{ name: 'x' }] }
};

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

        expect(beforeRequest).toHaveBeenCalledWith({
            method: 'POST',
            path: '/api/v2/tags',
            body: { type: 'json', value: {} }
        });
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

        expect(beforeRequest).toHaveBeenCalledWith(WRITE_REQUEST, RUN_SIGNAL);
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

        expect(beforeRequest).toHaveBeenCalledWith(WRITE_REQUEST, RUN_SIGNAL);
        expect(result.success).toBe(false);
        expect(result.error?.code).toBe('TIMEOUT');
        // 500 ms held, then the rest of the 300 ms budget: well short of the 2 s sleep.
        expect(Date.now() - startedAt).toBeLessThan(1500);
    });

    it.each([
        [
            'throws',
            () => {
                throw new Error('approval service down');
            }
        ],
        ['rejects', () => Promise.reject(new Error('approval service down'))]
    ])(
        'fails the request with a PolicyError, unsent, when beforeRequest %s',
        async (_label, approve) => {
            const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest: approve });

            const error = await dotcms
                .request({ method: 'POST', path: '/api/v2/tags', body: [] })
                .catch((e: unknown) => e);

            expect(error).toBeInstanceOf(PolicyError);
            expect((error as Error).message).toBe(
                'Request POST /api/v2/tags was not approved: approval service down'
            );
            expect(fetchMock).not.toHaveBeenCalled();
        }
    );

    describe('when the run ends before the person answers', () => {
        /** A host that holds every write until the test answers it, and keeps what it was given. */
        const holdWrites = () => {
            const held: Array<{ answer: (allowed: boolean) => void; signal?: AbortSignal }> = [];
            const beforeRequest = (
                { method }: { method: string },
                options?: { signal?: AbortSignal }
            ): boolean | Promise<boolean> =>
                method === 'GET' ||
                new Promise<boolean>((answer) => held.push({ answer, signal: options?.signal }));

            return { held, beforeRequest };
        };

        it('tells the host the run ended, for a request the code did not wait for', async () => {
            const { held, beforeRequest } = holdWrites();
            const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest });

            const result = await dotcms.run(`${UNAWAITED_WRITE} return 'started';`);

            expect(result).toMatchObject({ success: true, value: 'started' });
            expect(held).toHaveLength(1);
            expect(held[0].signal?.aborted).toBe(true);
        });

        it('tells the host the run ended, for the write left over when another one failed', async () => {
            let writes = 0;
            const held: Array<{ answer: (allowed: boolean) => void; signal?: AbortSignal }> = [];
            const dotcms = createRuntime({
                url: URL_,
                token: 't',
                // Denies the first write at once and holds the second.
                beforeRequest: ({ method }, options) => {
                    if (method === 'GET') return true;
                    writes += 1;
                    return writes === 1
                        ? false
                        : new Promise<boolean>((answer) =>
                              held.push({ answer, signal: options?.signal })
                          );
                }
            });

            const result = await dotcms.run(`await Promise.all([
                api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'a' }] }),
                api.request({ method: 'POST', path: '/api/v2/tags', body: [{ name: 'b' }] })
            ]); return 'both';`);

            expect(result.error?.code).toBe('POLICY');
            expect(held).toHaveLength(1);
            expect(held[0].signal?.aborted).toBe(true);
        });

        it('never sends the request, even when the host allows it afterwards', async () => {
            const { held, beforeRequest } = holdWrites();
            const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest });
            await dotcms.run(`${UNAWAITED_WRITE} return 1;`);

            held[0].answer(true);
            await sleep(10);

            expect(fetched()).not.toContain('POST /api/v2/tags');
        });

        it('stops waiting for a host that ignores the signal and never answers', async () => {
            const onCall = vi.fn();
            const dotcms = createRuntime({
                url: URL_,
                token: 't',
                onCall,
                beforeRequest: ({ method }) =>
                    method === 'GET' || new Promise<boolean>(() => undefined)
            });

            await dotcms.run(`${UNAWAITED_WRITE} return 1;`);
            await sleep(10);

            // The write settled, unsent, once its run ended: onCall reports every request's end.
            expect(onCall).toHaveBeenCalledWith(
                expect.objectContaining({ method: 'POST', path: '/api/v2/tags', ok: false })
            );
            expect(fetched()).not.toContain('POST /api/v2/tags');
        });
    });
});

describe('what beforeRequest is shown', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    /** The one request `beforeRequest` was asked about. */
    const asked = (beforeRequest: ReturnType<typeof vi.fn>) => beforeRequest.mock.calls[0][0];

    it('gets the query and the JSON body as they are sent', async () => {
        const beforeRequest = vi.fn().mockResolvedValue(true);
        const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest });

        await dotcms.request({
            method: 'PUT',
            path: '/api/v1/workflow/actions/default/fire/PUBLISH?language=1',
            query: { indexPolicy: 'WAIT_FOR', limit: 2, live: true },
            body: { contentlet: { title: 'Hi' }, when: new Date(0), dropped: undefined }
        });

        const request = asked(beforeRequest);
        expect(request).toEqual({
            method: 'PUT',
            path: '/api/v1/workflow/actions/default/fire/PUBLISH',
            query: { language: '1', indexPolicy: 'WAIT_FOR', limit: '2', live: 'true' },
            body: {
                type: 'json',
                value: { contentlet: { title: 'Hi' }, when: '1970-01-01T00:00:00.000Z' }
            }
        });
        const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
        expect(Object.fromEntries(new URL(url).searchParams)).toEqual(request.query);
        expect(JSON.parse(String(init.body))).toEqual(request.body.value);
    });

    it('describes a multipart body by field and file, never with the bytes', async () => {
        // Denied, so the `url` file is never downloaded: approval comes before any download.
        const beforeRequest = vi.fn().mockResolvedValue(false);
        const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest });
        const data = btoa('hello');

        const sending = dotcms.request({
            method: 'POST',
            path: '/api/v1/workflow/actions/default/fire/NEW',
            formData: {
                json: '{"contentlet":{"contentType":"FileAsset"}}',
                file: { name: 'hello.txt', type: 'text/plain', data },
                logo: { name: 'logo.png', type: 'image/png', blob: new Blob(['1234567']) },
                remote: { name: 'r.jpg', type: 'image/jpeg', url: 'https://example.com/r.jpg' }
            }
        });

        await expect(sending).rejects.toBeInstanceOf(PolicyError);
        const request = asked(beforeRequest);
        expect(request.body).toEqual({
            type: 'multipart',
            fields: {
                json: '{"contentlet":{"contentType":"FileAsset"}}',
                file: { file: 'hello.txt', type: 'text/plain', size: 5 },
                logo: { file: 'logo.png', type: 'image/png', size: 7 },
                remote: { file: 'r.jpg', type: 'image/jpeg', url: 'https://example.com/r.jpg' }
            }
        });
        expect(JSON.stringify(request)).not.toContain(data);
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('gets neither a query nor a body when none is sent', async () => {
        const beforeRequest = vi.fn().mockResolvedValue(true);
        const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest });

        // A body on a GET is never sent, so it is not shown either.
        await dotcms.request({ path: '/api/v2/tags', body: { ignored: true } });

        expect(Object.keys(asked(beforeRequest))).toEqual(['method', 'path']);
    });

    it('is not asked about a request whose body could never be sent', async () => {
        const beforeRequest = vi.fn().mockResolvedValue(true);
        const dotcms = createRuntime({ url: URL_, token: 't', beforeRequest });

        await expect(
            dotcms.request({
                method: 'POST',
                path: '/api/v2/tags',
                body: {},
                formData: { a: 'b' }
            })
        ).rejects.toBeInstanceOf(ValidationError);
        expect(beforeRequest).not.toHaveBeenCalled();
        expect(fetchMock).not.toHaveBeenCalled();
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

        expect(beforeRequest).toHaveBeenCalledWith(WRITE_REQUEST, RUN_SIGNAL);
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
