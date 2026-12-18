import { vi } from 'vitest';

import {
    createRequestBudget as createBrowserRequestBudget,
    DEFAULT_REQUESTS_PER_CALL,
    DEFAULT_REQUESTS_PER_TURN,
    dotcmsConnection as browserConnection
} from './browser';
import { NODE_PLATFORM } from './platform/node';
import { createRequestBudget, createRuntime } from './runtime';
import { ValidationError } from './sandbox/errors';
import { executeTool } from './tools/definitions/execute';
import { dotcmsConnection } from './tools/toolkit/connection';

import type { CodeToolResult } from './tools/toolkit/results';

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

/**
 * Model code that makes `n` requests in a loop, carrying on past a refusal, and returns what
 * each one ended as: `ok`, or the error's code and message.
 */
const requests = (n: number, request = "{ path: '/api/v2/tags' }") =>
    `const out = [];
     for (let i = 0; i < ${n}; i++) {
         try { await api.request(${request}); out.push('ok'); }
         catch (e) { out.push(e.code + ': ' + e.message); }
     }
     return out;`;

describe('request budget', () => {
    const fetchMock = vi.fn();

    beforeEach(() => {
        fetchMock.mockReset();
        fetchMock.mockResolvedValue(jsonResponse({ entity: [] }));
        global.fetch = fetchMock as unknown as typeof fetch;
    });

    /** How many requests reached `fetch` for `path` (the runtime's context reads are others). */
    const sent = (path = '/api/v2/tags') =>
        fetchMock.mock.calls.filter(([url]) => new URL(String(url)).pathname === path).length;

    it('exports its defaults from the browser entry, and uses them when given no limits', () => {
        expect(DEFAULT_REQUESTS_PER_CALL).toBe(20);
        expect(DEFAULT_REQUESTS_PER_TURN).toBe(50);

        const budget = createBrowserRequestBudget();

        expect(budget.perCall).toBe(DEFAULT_REQUESTS_PER_CALL);
        expect(budget.perTurn).toBe(DEFAULT_REQUESTS_PER_TURN);
    });

    it('refuses a limit that is not a positive whole number', () => {
        for (const bad of [0, -1, 1.5, NaN]) {
            expect(() => createRequestBudget({ perCall: bad })).toThrow(ValidationError);
            expect(() => createRequestBudget({ perTurn: bad })).toThrow(ValidationError);
        }
    });

    it('refuses request N+1 of one run before it reaches fetch', async () => {
        const budget = createRequestBudget({ perCall: 3, perTurn: 100 });
        const dotcms = createRuntime({ url: URL_, token: 't', budget });

        const result = await dotcms.run<string[]>(requests(5));

        expect(sent()).toBe(3);
        expect(result.value?.slice(0, 3)).toEqual(['ok', 'ok', 'ok']);
        expect(result.value?.[3]).toMatch(/^POLICY: /);
        expect(result.value?.[3]).toMatch(/GET \/api\/v2\/tags/);
        expect(result.value?.[3]).toMatch(/3 requests per call/);
    });

    it('starts each run with a fresh per-call count', async () => {
        const budget = createRequestBudget({ perCall: 2, perTurn: 100 });
        const dotcms = createRuntime({ url: URL_, token: 't', budget });

        await dotcms.run(requests(2));
        const second = await dotcms.run<string[]>(requests(2));

        expect(second.value).toEqual(['ok', 'ok']);
        expect(sent()).toBe(4);
    });

    it('does not count the instance context the runtime reads before the code runs', async () => {
        const budget = createRequestBudget({ perCall: 1, perTurn: 1 });
        const dotcms = createRuntime({ url: URL_, token: 't', budget });

        const result = await dotcms.run<string[]>(requests(1));

        expect(fetchMock.mock.calls.length).toBeGreaterThan(1);
        expect(result.value).toEqual(['ok']);
    });

    it('refuses across runs once the turn is used up, and allows again after startTurn', async () => {
        const budget = createRequestBudget({ perCall: 10, perTurn: 3 });
        const dotcms = createRuntime({ url: URL_, token: 't', budget });

        const first = await dotcms.run<string[]>(requests(2));
        const second = await dotcms.run<string[]>(requests(2));

        expect(first.value).toEqual(['ok', 'ok']);
        expect(second.value?.[0]).toBe('ok');
        expect(second.value?.[1]).toMatch(/^POLICY: .*3 requests per turn/);
        expect(sent()).toBe(3);

        budget.startTurn();
        const third = await dotcms.run<string[]>(requests(2));

        expect(third.value).toEqual(['ok', 'ok']);
        expect(sent()).toBe(5);
    });

    it('counts requests the policy refused and the user denied', async () => {
        const budget = createRequestBudget({ perCall: 2, perTurn: 100 });
        const dotcms = createRuntime({
            url: URL_,
            token: 't',
            allow: ['/api/v2'],
            beforeRequest: ({ method }) => method === 'GET',
            budget
        });

        const result = await dotcms.run<string[]>(
            `const out = [];
             for (const request of [
                 { path: '/api/v1/site' },
                 { method: 'POST', path: '/api/v2/tags', body: [] },
                 { path: '/api/v2/tags' }
             ]) {
                 try { await api.request(request); out.push('ok'); }
                 catch (e) { out.push(e.message); }
             }
             return out;`
        );

        expect(result.value?.[0]).toMatch(/rejected by policy/);
        expect(result.value?.[1]).toMatch(/denied by the user/);
        expect(result.value?.[2]).toMatch(/2 requests per call/);
        expect(sent()).toBe(0);
    });

    it('refuses nothing when no budget is given', async () => {
        const dotcms = createRuntime({ url: URL_, token: 't' });

        const result = await dotcms.run<string[]>(requests(60));

        expect(result.value?.every((r) => r === 'ok')).toBe(true);
        expect(sent()).toBe(60);
    });

    it('applies to the execute tool through its connection', async () => {
        const budget = createRequestBudget({ perCall: 1, perTurn: 100 });
        const tool = executeTool(dotcmsConnection({ url: URL_, token: 't', budget }));

        const output = (await tool.execute({ code: requests(2) })) as CodeToolResult;

        expect(output.result).toContain('"ok"');
        expect(output.result).toMatch(/POLICY: .*1 requests per call/);
        expect(sent()).toBe(1);
    });

    it('applies to a browser connection the same way', async () => {
        const budget = createBrowserRequestBudget({ perCall: 1, perTurn: 100 });
        // Node's sandbox stands in for the Web Worker, which this environment lacks.
        const tool = executeTool(
            browserConnection(
                { url: URL_, token: 't', budget },
                { createSandbox: NODE_PLATFORM.createSandbox }
            )
        );

        const output = (await tool.execute({ code: requests(2) })) as CodeToolResult;

        expect(output.result).toMatch(/POLICY: .*1 requests per call/);
        expect(sent()).toBe(1);
    });
});
